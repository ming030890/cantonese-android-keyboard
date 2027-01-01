package com.madeinhk.cantonesevoicekeyboard

import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import com.madeinhk.cantonesevoicekeyboard.quick.QuickInputCoordinator
import com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardAction
import com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardInputMode
import com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardRenderState
import com.madeinhk.cantonesevoicekeyboard.ui.keyboard.NumPadVariant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import com.madeinhk.cantonesevoicekeyboard.english.*

internal class KeyboardSessionController(
    private val editor: KeyboardEditor,
    private val settings: KeyboardSessionSettings,
    private val context: Context? = null,
    createDependencies: (KeyboardEditor, () -> Long, () -> Boolean) -> KeyboardSessionDependencies,
) {
    constructor(service: InputMethodService) : this(
        editor = ImeEditor({ service.currentInputConnection }, { service.currentInputEditorInfo }),
        settings = KeyboardSessionSettings(
            enabledLayouts = { KeyboardSettings.getEnabledLayouts(service) },
            quickVersion = { KeyboardSettings.getQuickVersion(service) },
            autoCapitalizationEnabled = { KeyboardSettings.isAutoCapitalizationEnabled(service) },
            simplifiedOutputEnabled = { KeyboardSettings.isSimplifiedOutputEnabled(service) },
            setSimplifiedOutputEnabled = { KeyboardSettings.setSimplifiedOutputEnabled(service, it) },
        ),
        context = service,
        createDependencies = { editor, currentSession, isVisible ->
            val voice = VoiceInputCoordinator(service, editor, currentSession, isVisible)
            val quick = QuickInputCoordinator(service, editor, KeyboardSettings.getQuickVersion(service))
            val handwriting = HandwritingInputCoordinator(
                context = service,
                editor = editor,
                currentSession = currentSession,
                isInputViewVisible = isVisible,
                stopVoiceInput = voice::stopForHandwriting,
                predictionProvider = quick::getPredictions,
            )
            val suggestions = KeyboardSuggestionCoordinator(service, editor, isVisible) { handwriting.accept() }
            val autocorrectMemory = UserAutocorrectMemory(
                storageFile = java.io.File(service.filesDir, "user_autocorrect_memory.json"),
                allowsLearning = editor::isPersonalizedLearningAllowed,
            )
            val english = EnglishInputCoordinator(editor,
                {
                    SharedLmEnglishEngine(quick::englishContextHandle, memory = autocorrectMemory)
                },
                CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
                onError = { android.util.Log.e("EnglishInputCoordinator", "English candidate engine failed", it) },
                sharedSuggestions = true,
                unifiedEngine = NativeSharedSuggestions(quick::englishContextHandle),
                memory = autocorrectMemory)
            val specialFields = SharedPreferencesSpecialFieldStore(service)
            val scriptConverter = com.madeinhk.cantonesevoicekeyboard.opencc.NativeOpenCc(service)
            KeyboardSessionDependencies(voice, quick, handwriting, suggestions, english, specialFields, scriptConverter)
        },
    )

    private var inputViewSession = 0L
    private var inputViewVisible = false
    private val dependencies = createDependencies(editor, { inputViewSession }, { inputViewVisible })
    private val voice = dependencies.voice
    private val quick = dependencies.quick
    private val handwriting = dependencies.handwriting
    private val suggestions = dependencies.suggestions
    private val english = dependencies.english
    private val specialFields = dependencies.specialFields
    private val scriptConverter = dependencies.scriptConverter
    private val _simplifiedOutput = MutableStateFlow(settings.simplifiedOutputEnabled())
    val simplifiedOutput = _simplifiedOutput.asStateFlow()

    private fun convertOutput(text: String): String {
        if (!_simplifiedOutput.value || text.isEmpty() || text.all { it.code <= 0x7F }) return text
        return scriptConverter?.toSimplified(text) ?: text
    }

    private fun convertContextToTraditional(text: String): String {
        if (!_simplifiedOutput.value || text.isEmpty() || text.all { it.code <= 0x7F }) return text
        return scriptConverter?.toTraditional(text) ?: text
    }

    fun toggleSimplifiedOutput() {
        val next = !_simplifiedOutput.value
        _simplifiedOutput.value = next
        settings.setSimplifiedOutputEnabled(next)
        quick.invalidateSuggestions()
        if (_keyboardInputMode.value == KeyboardInputMode.Handwriting) {
            handwriting.refreshPredictions()
        }
    }

    init {
        quick.outputTransform = ::convertOutput
        quick.contextToTraditional = ::convertContextToTraditional
        (handwriting as? HandwritingInputCoordinator)?.let {
            it.outputTransform = ::convertOutput
            it.contextToTraditional = ::convertContextToTraditional
        }
        (voice as? VoiceInputCoordinator)?.outputTransform = ::convertOutput
        handwriting.onRecognitionApplied = { _handwritingSession.value++ }
        quick.canRefreshPersonalization = {
            _keyboardInputMode.value == KeyboardInputMode.Quick &&
                english?.inspectingWord != true &&
                english?.hasSwipeCandidates != true
        }
        english?.onContextRevised = { refreshPredictions() }
        english?.onAutocorrectEpisode = { episode ->
            AutocorrectTelemetryStore.record(context, episode)
        }
        english?.onSwipeEpisode = { episode ->
            SwipeTelemetryStore.record(context, episode)
        }
        english?.autoCapitalizationEnabled = settings.autoCapitalizationEnabled
        english?.quickEnglishEnabled = { autocorrectActive(KeyboardInputMode.Quick) }
        english?.attachQuick(quick)
        if (english?.hasUnifiedSuggestions == true) english.onCursorCandidates = { words ->
            quick.publishCursorCandidates(words.map { com.madeinhk.cantonesevoicekeyboard.quick.QuickCandidate(it.text, it.rank) })
        }
    }
    private var editorAllowsEnglish = true
    private val _swipeEnabled = MutableStateFlow(true)
    val swipeEnabled = _swipeEnabled.asStateFlow()
    private val _activeTableMethodId = MutableStateFlow(quick.activeMethodSpec().id)
    val activeTableMethodId = _activeTableMethodId.asStateFlow()
    private var activeSpecialField: SpecialFieldKind? = null
    private var userEditedCurrentField = false
    private val _fieldCandidates = MutableStateFlow<List<com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate>>(emptyList())
    val fieldCandidates = _fieldCandidates.asStateFlow()
    private val _emailBottomRow = MutableStateFlow(false)
    val emailBottomRow = _emailBottomRow.asStateFlow()
    private val _numPadVariant = MutableStateFlow(NumPadVariant.Number)
    val numPadVariant = _numPadVariant.asStateFlow()
    private var textPanel = KeyboardInputMode.Quick
    private var quickSwipeAutoSpaceInserted = false
    private var pendingTouch: EnglishTouchEvidence? = null
    private val boundaryQueue by lazy { english?.let { BoundaryTransactionQueue(it.scope) } }
    private fun queueEditorAction(action: () -> Unit): Boolean {
        if (boundaryQueue?.waiting != true) return false
        val touch=pendingTouch;pendingTouch=null
        return boundaryQueue!!.enqueue { pendingTouch=touch;action() }
    }
    private fun waitForBoundary(action: () -> Unit): Boolean {
        if (english?.needsBoundaryTransaction()!=true) return false
        return boundaryQueue?.begin({ english.settleBoundary() }, action,{english.settleContextRevision()}) == true
    }
    private fun flushBoundaryLiteral() {
        english?.cancelBoundaryCorrection()
        boundaryQueue?.flushLiteral()
    }

    private fun autocorrectActive(mode: KeyboardInputMode = textPanel): Boolean = english != null && editorAllowsEnglish &&
        when (mode) {
            KeyboardInputMode.Quick -> quick.activeMethodSpec().bilingualEnglishEnabled &&
                settings.autocorrectEnabled(quick.activeMethodSpec().id)
            KeyboardInputMode.AlphaNum -> settings.autocorrectEnabled(KeyboardSettings.LAYOUT_ENGLISH)
            else -> false
        }

    private fun isSwipeAllowedForMode(mode: KeyboardInputMode = _keyboardInputMode.value): Boolean =
        editorAllowsEnglish && when (mode) {
            KeyboardInputMode.AlphaNum -> true
            KeyboardInputMode.Quick -> quick.activeMethodSpec().swipeSupported
            else -> false
        }

    private fun refreshSwipeEnabled() {
        _swipeEnabled.value = isSwipeAllowedForMode()
    }

    val uiState = voice.state
    val volumeLevel = voice.volume
    private val _chinesePunctuation = MutableStateFlow(true)
    val chinesePunctuation = _chinesePunctuation.asStateFlow()

    private fun refreshPunctuation(textBefore: String? = null) {
        val composingEnglish = english?.word?.isNotEmpty() == true &&
            !(english.quick && !quick.activeMethodSpec().bilingualEnglishEnabled)
        if (_keyboardInputMode.value == KeyboardInputMode.Number ||
            activeSpecialField == SpecialFieldKind.Email ||
            composingEnglish
        ) {
            _chinesePunctuation.value = false
            return
        }
        val rawText = textBefore ?: editor.getTextBeforeCursor(64)
        val text = if (quick.hasActiveInput() && !quick.activeMethodSpec().bilingualEnglishEnabled) {
            rawText?.removeSuffix(quick.getComposingText())
        } else {
            rawText
        }
        _chinesePunctuation.value = SmartPunctuation.isChineseContext(
            text, _keyboardInputMode.value,
            isComposingQuick = quick.hasActiveInput() && quick.activeMethodSpec().bilingualEnglishEnabled,
            isComposingEnglish = false,
        )
    }

    private fun resolvePunctuation(text: String): String {
        refreshPunctuation()
        return if (text.length == 1 && SmartPunctuation.isPunctuation(text[0]))
            SmartPunctuation.toSmartPunctuation(text, _chinesePunctuation.value, editor.getTextBeforeCursor(64))
        else text
    }
    val handwritingCandidates = handwriting.candidates
    val handwritingComposing = handwriting.composingCandidate
    val cursorWordActive = english?.cursorWordActive ?: MutableStateFlow(false)
    val englishCandidates = english?.candidates ?: MutableStateFlow(emptyList<com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate>())
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val quickCandidates = if (english?.hasUnifiedSuggestions == true) quick.joinedCandidates else if (english == null) quick.candidates else combine(quick.candidates, english.candidates) { chinese, words ->
        val englishOwnsRow = english.inspectingWord || english.hasSwipeCandidates
        val mix = englishOwnsRow || (english.quick && english.word == quick.getComposingText() && autocorrectActive(KeyboardInputMode.Quick))
        Triple(chinese, if (mix) words else emptyList(), if (englishOwnsRow) null else quick.getComposingText())
    }.transformLatest { (chinese, words, code) ->
        if (code == null) emit(words) else if (words.isEmpty()) emit(chinese) else if (code.length == 2) {
            // A complete Quick code keeps every Chinese match ahead of English
            // suggestions, even when the surrounding text is English.
            // Also skip mixed ranking while Chinese lookup is pending: ranking
            // the literal English code alone competes for the same native LM.
            emit((chinese + words).distinctBy { it.text }.mapIndexed { i, candidate -> candidate.copy(rank = i) })
        } else {
            // Chinese lookup is already ranked. Make it usable immediately while
            // the English worker prepares the final bilingual ordering.
            emit(chinese)
            // Phrase output is bounded at 100, within JNI's 128-candidate limit
            // with English. Only a one-letter root keeps the existing small
            // shortlist: its dictionary can contain hundreds of single characters.
            val participating = if (code.length == 1) chinese.take(8) else chinese
            val pool = (participating + words).map { it.text }.distinct()
            val rankedTop = english.rankCandidates(pool)
            val ranked = rankedTop + chinese.filter { it.text !in rankedTop }.map { it.text }
            if (code == quick.getComposingText())
                emit(ranked.mapIndexed { i, text -> com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate(text, i) })
        }
    }.stateIn(english.scope, SharingStarted.Eagerly, emptyList())
    val handwritingRecognizing = handwriting.recognizing
    val handwritingError = handwriting.error
    val autofillSuggestionView = suggestions.autofillSuggestionView
    val clipboardSuggestion = suggestions.clipboardSuggestion

    private val _keyboardAction = MutableStateFlow(KeyboardAction.Enter)
    val keyboardAction = _keyboardAction.asStateFlow()

    private val _shiftState = MutableStateFlow(ShiftState.Off)
    val shiftState = _shiftState.asStateFlow()
    private var lastShiftTapTime = 0L
    private var manualShift = false
    private var currentEditorInfo: EditorInfo? = null

    /** Read after an event or after advancing the test scheduler for asynchronous work. */
    fun renderState() = KeyboardRenderState(
        voiceEnabled = voice.enabled,
        voice = uiState.value,
        volume = volumeLevel.value,
        action = keyboardAction.value,
        inputMode = keyboardInputMode.value,
        numPadVariant = _numPadVariant.value,
        shiftState = _shiftState.value,
        clipboard = clipboardSuggestion.value,
        inspectingWord = cursorWordActive.value,
        handwritingCandidates = handwritingCandidates.value,
        handwritingComposing = handwritingComposing.value,
        quickCandidates = quickCandidates.value,
        englishCandidates = englishCandidates.value,
        fieldCandidates = fieldCandidates.value,
        emailBottomRow = emailBottomRow.value,
        chinesePunctuation = chinesePunctuation.value,
        swipeEnabled = _swipeEnabled.value,
        activeTableMethodId = _activeTableMethodId.value,
        simplifiedOutput = _simplifiedOutput.value,
        handwritingBusy = handwritingRecognizing.value,
        handwritingError = handwritingError.value,
        handwritingSession = handwritingSession.value,
        keyboardSession = keyboardSession.value,
    )

    fun onToggleShift(now: Long = System.currentTimeMillis()) {
        when (_shiftState.value) {
            ShiftState.CapsLock -> {
                _shiftState.value = ShiftState.Off
                manualShift = false
                lastShiftTapTime = 0L
            }
            ShiftState.Shifted -> {
                if (now - lastShiftTapTime in 1 until 400L) {
                    _shiftState.value = ShiftState.CapsLock
                    manualShift = true
                } else {
                    _shiftState.value = ShiftState.Off
                    manualShift = false
                }
                lastShiftTapTime = now
            }
            ShiftState.Off -> {
                _shiftState.value = ShiftState.Shifted
                manualShift = true
                lastShiftTapTime = now
            }
        }
    }

    fun refreshAutoCapitalization(textBefore: String? = null) {
        if (_shiftState.value == ShiftState.CapsLock) return
        if (_keyboardInputMode.value !in setOf(KeyboardInputMode.AlphaNum, KeyboardInputMode.Quick)) {
            if (!manualShift) _shiftState.value = ShiftState.Off
            return
        }
        val isAllCharacters = (currentEditorInfo?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0
        if (isAllCharacters) {
            _shiftState.value = ShiftState.Shifted
            manualShift = false
        } else if (!manualShift) {
            _shiftState.value = ShiftState.Off
        }
    }

    private var lastUserSelectedLayout: KeyboardInputMode? = null

    private fun isLayoutSupported(mode: KeyboardInputMode, enabled: Set<String>): Boolean =
        when (mode) {
            KeyboardInputMode.Quick -> com.madeinhk.cantonesevoicekeyboard.ime.InputMethodRegistry
                .allTableMethods().any { it.id in enabled }
            KeyboardInputMode.AlphaNum -> enabled.contains(KeyboardSettings.LAYOUT_ENGLISH)
            KeyboardInputMode.Handwriting -> enabled.contains(KeyboardSettings.LAYOUT_HANDWRITING)
            KeyboardInputMode.Number -> true
        }

    private fun defaultInputMode(enabled: Set<String>): KeyboardInputMode =
        when {
            com.madeinhk.cantonesevoicekeyboard.ime.InputMethodRegistry
                .allTableMethods().any { it.id in enabled } -> KeyboardInputMode.Quick
            enabled.contains(KeyboardSettings.LAYOUT_ENGLISH) -> KeyboardInputMode.AlphaNum
            enabled.contains(KeyboardSettings.LAYOUT_HANDWRITING) -> KeyboardInputMode.Handwriting
            else -> KeyboardInputMode.Quick
        }

    private val _keyboardInputMode = MutableStateFlow(
        defaultInputMode(settings.enabledLayouts())
    )
    val keyboardInputMode = _keyboardInputMode.asStateFlow()
    private val _handwritingSession = MutableStateFlow(0L)
    val handwritingSession = _handwritingSession.asStateFlow()

    fun onStartInput(info: EditorInfo?, restarting: Boolean, systemSubtypeId: Int? = null) {
        currentEditorInfo = info
        manualShift = false
        if (!restarting) userEditedCurrentField = false
        systemSubtypeId?.let { id ->
            val enabled = settings.enabledLayouts()
            KeyboardSubtypes.tableMethodId(id, enabled)?.let { methodId ->
                applyTableMethod(methodId)
            }
            KeyboardSubtypes.mode(id, enabled)?.let { lastUserSelectedLayout = it }
        }
        boundaryQueue?.discard()
        if (restarting) finishEnglishLiteral() else english?.reset()
        english?.reloadBackend()
        updateEditorPresentation(info)
        advanceSession()
        handwriting.onInputStarted()
        suggestions.onInputStarted()
        if (!restarting) voice.finish(releaseModel = false, session = inputViewSession)
        val initialText = if (Build.VERSION.SDK_INT >= 30) {
            info?.getInitialTextBeforeCursor(256, 0)?.toString()
        } else null
        refreshSpecialFieldCandidates(initialText)
        refreshAutoCapitalization(initialText)
    }

    private val _keyboardSession = MutableStateFlow(0L)
    val keyboardSession = _keyboardSession.asStateFlow()

    fun onStartInputView(info: EditorInfo?) {
        currentEditorInfo = info
        manualShift = false
        _simplifiedOutput.value = settings.simplifiedOutputEnabled()
        _keyboardSession.value++
        if (quick.activeMethodSpec().id == KeyboardSettings.LAYOUT_QUICK) {
            quick.setVersion(settings.quickVersion())
        }
        updateEditorPresentation(info)
        ensureValidInputMode()
        suggestions.onInputStarted()
        inputViewVisible = true
        val session = advanceSession()
        voice.onInputViewStarted(session)
        handwriting.onInputViewStarted(session)
        val initialText = if (Build.VERSION.SDK_INT >= 30) {
            info?.getInitialTextBeforeCursor(256, 0)?.toString()
        } else null
        refreshPredictions(initialText)
        // Opening the keyboard in the middle of committed text may not produce
        // a subsequent selection callback. Inspect that word immediately.
        if (editor.getTextAfterCursor(1)?.firstOrNull()?.let { it.isAsciiLetter() || it in "'’" } == true)
            inspectCursorWord()
    }

    private fun ensureValidInputMode() {
        val forcedMode = keyboardInputModeFor(currentEditorInfo)
        if (forcedMode == KeyboardInputMode.Number || forcedMode == KeyboardInputMode.AlphaNum) return
        val enabledLayouts = settings.enabledLayouts()
        if (!isLayoutSupported(_keyboardInputMode.value, enabledLayouts)) {
            _keyboardInputMode.value = defaultInputMode(enabledLayouts)
        }
        ensureValidTableMethod(enabledLayouts)
    }

    private fun ensureValidTableMethod(enabledLayouts: Set<String>) {
        if (_keyboardInputMode.value != KeyboardInputMode.Quick) return
        if (_activeTableMethodId.value in enabledLayouts) return
        com.madeinhk.cantonesevoicekeyboard.ime.InputMethodRegistry
            .allTableMethods()
            .firstOrNull { it.id in enabledLayouts }
            ?.let { applyTableMethod(it.id) }
    }

    fun onFinishInput() {
        flushBoundaryLiteral()
        finishEnglishLiteral()
        // Commit unfinished literal input while this session still owns the editor.
        quick.accept()
        handwriting.discard()
        recordActiveSpecialFieldIfAllowed(explicitSubmit = false)
        _fieldCandidates.value = emptyList()
        advanceSession()
        suggestions.onInputFinished()
        finishSession(releaseModel = false)
    }

    fun onFinishInputView() {
        flushBoundaryLiteral()
        finishEnglishLiteral()
        // Commit unfinished literal input while this session still owns the editor.
        quick.accept()
        handwriting.discard()
        recordActiveSpecialFieldIfAllowed(explicitSubmit = false)
        _fieldCandidates.value = emptyList()
        suggestions.onInputFinished()
        inputViewVisible = false
        finishSession(releaseModel = true)
    }

    fun onWindowHidden() {
        flushBoundaryLiteral()
        finishEnglishLiteral()
        // Commit unfinished literal input while this session still owns the editor.
        quick.accept()
        handwriting.discard()
        recordActiveSpecialFieldIfAllowed(explicitSubmit = false)
        _fieldCandidates.value = emptyList()
        advanceSession()
        suggestions.onInputFinished()
        inputViewVisible = false
        finishSession(releaseModel = true)
    }

    private fun refreshSpecialFieldCandidates(cachedTextBefore: String? = null) {
        val kind = activeSpecialField
        if (kind == null || quick.hasActiveInput() || handwriting.hasActiveInput()) {
            _fieldCandidates.value = emptyList()
            return
        }
        val before = cachedTextBefore ?: editor.getTextBeforeCursor(256).orEmpty()
        val after = editor.getTextAfterCursor(256).orEmpty()
        _fieldCandidates.value = specialFieldCandidates(kind, before + after, specialFields.values(kind))
    }

    private fun recordActiveSpecialFieldIfAllowed(explicitSubmit: Boolean) {
        val kind = activeSpecialField ?: return
        if (!explicitSubmit && !userEditedCurrentField) return
        if (!editor.isPersonalizedLearningAllowed()) return
        val before = editor.getTextBeforeCursor(256).orEmpty()
        val after = editor.getTextAfterCursor(256).orEmpty()
        specialFields.record(kind, before + after)
        userEditedCurrentField = false
    }

    private fun refreshPredictions(cachedTextBefore: String? = null) {
        val textBefore = cachedTextBefore ?: editor.getTextBeforeCursor(256)
        refreshPunctuation(textBefore)
        refreshAutoCapitalization(textBefore)
        refreshSpecialFieldCandidates(textBefore)
        if (!inputViewVisible || english?.inspectingWord == true || english?.hasSwipeCandidates == true) return
        when (_keyboardInputMode.value) {
            KeyboardInputMode.AlphaNum -> if(autocorrectActive()) english?.refreshNextWords()
            KeyboardInputMode.Quick -> quick.refreshPredictions()
            KeyboardInputMode.Handwriting -> handwriting.refreshPredictions()
            else -> {}
        }
    }

    fun onSelectionChanged() {
        suggestions.onSelectionChanged()
        refreshPredictions()
    }

    fun onSelectionChanged(newStart: Int, newEnd: Int, composingEnd: Int) {
        if (boundaryQueue?.waiting == true && (newStart!=newEnd ||
                (composingEnd>=0 && newStart!=composingEnd))) boundaryQueue?.discard()
        val wasQuick = english?.quick == true && english.word.isNotEmpty()
        english?.onSelectionChanged(newStart, newEnd, composingEnd)
        if (wasQuick && english.word.isEmpty()) quick.completeExternalCommit()
        if (editor.cursorSelection() == (newStart to newEnd)) inspectCursorWord()
        onSelectionChanged()
    }

    private fun inspectCursorWord() {
        val mode = _keyboardInputMode.value
        val allowsCursorEnglish = mode == KeyboardInputMode.AlphaNum ||
            (mode == KeyboardInputMode.Quick && quick.activeMethodSpec().bilingualEnglishEnabled)
        if (inputViewVisible && editorAllowsEnglish && allowsCursorEnglish &&
            !quick.hasActiveInput()) english?.inspectWordAtCursor()
    }

    fun onTouchEvidence(evidence: EnglishTouchEvidence?) { pendingTouch = evidence }

    /** Symbols keep the originating language owner; emoji ends the literal word. */
    fun onVisiblePanelChanged(mode: KeyboardInputMode?) {
        pendingTouch = null
        if (mode == null) {
            finishEnglishLiteral()
            quick.accept()
            if (handwriting.hasActiveInput()) { handwriting.accept(); refreshPunctuation() }
            refreshSpecialFieldCandidates()
            return
        }
        if (mode == KeyboardInputMode.Number) {
            if (handwriting.hasActiveInput()) { handwriting.accept(); refreshPunctuation() }
            refreshSpecialFieldCandidates()
            return
        }
        if (mode != textPanel) { finishEnglishLiteral(); quick.accept(); handwriting.accept() }
        textPanel = mode
        refreshAutoCapitalization()
        refreshSpecialFieldCandidates()
    }

    private fun finishEnglishLiteral() {
        if (english?.word?.isNotEmpty() == true) {
            val wasQuick = english.quick
            english.finish()
            if (wasQuick) quick.completeExternalCommit()
        }
        english?.reset()
    }

    private fun finishEnglishBoundary(delimiter: String): Boolean {
        val coordinator = english ?: return false
        if (coordinator.inspectingWord) coordinator.reset()
        if (coordinator.word.isEmpty()) return false
        val wasQuick = coordinator.quick
        if (wasQuick && !quick.activeMethodSpec().bilingualEnglishEnabled) return false
        val finished = coordinator.finish(delimiter, correct = autocorrectActive(),
            chineseMatch = wasQuick && quick.hasChineseCodeMatch())
        if (wasQuick) quick.completeExternalCommit()
        return finished
    }

    fun destroy() {
        boundaryQueue?.discard()
        inputViewVisible = false
        advanceSession()
        suggestions.onInputFinished()
        voice.destroy()
        handwriting.destroy()
        quick.close()
        english?.close()
        scriptConverter?.close()
    }

    fun createInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest =
        suggestions.createInlineSuggestionsRequest(uiExtras)

    fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean =
        suggestions.onInlineSuggestionsResponse(response)

    fun toggleRecording() {
        if (!voice.enabled) return
        if (!voice.isRecording()) {
            finishEnglishLiteral()
            quick.accept()
            handwriting.accept()
        }
        voice.toggle()
    }

    fun interruptVoiceInput() {
        voice.interrupt()
    }

    fun deleteSurroundingText() {
        if (queueEditorAction { deleteSurroundingText() }) return
        voice.interrupt()
        suggestions.onUserTyped()
        userEditedCurrentField = true
        pendingTouch = null
        if (english?.delete() == true) {
            if (english.quick && english.word.isNotEmpty()) quick.restoreComposingText(english.word)
            if (english.word.isEmpty()) {
                refreshPredictions()
            } else {
                refreshPunctuation()
                refreshSpecialFieldCandidates()
            }
        } else if (quick.hasActiveInput()) {
            quick.onDelete()
            if (autocorrectActive(KeyboardInputMode.Quick)) english?.observeQuick(quick.getComposingText(), null)
            refreshPunctuation()
            refreshSpecialFieldCandidates()
        } else if (handwriting.hasActiveInput()) {
            handwriting.discard()
            refreshPredictions()
        } else {
            editor.deleteSelectionOrPreviousCharacter()
            refreshPredictions()
        }
        refreshAutoCapitalization()
    }

    fun commitText(text: String) {
        if (queueEditorAction { commitText(text) }) return
        if (text.length == 1 && (text[0] in ",.!?;:" || text[0] in "，。！？；：") && waitForBoundary { commitText(text) }) return
        voice.interrupt()
        suggestions.onUserTyped()
        userEditedCurrentField = true

        val charToCommit = if (text.length == 1 && text[0].isLetter() && _shiftState.value.isUppercase && text[0].isLowerCase()) {
            text.uppercase()
        } else text

        if (_shiftState.value == ShiftState.Shifted && charToCommit.length == 1 && charToCommit[0].isLetter()) {
            _shiftState.value = ShiftState.Off
            manualShift = false
        }

        val evidence = pendingTouch.also { pendingTouch = null }
        if (autocorrectActive(KeyboardInputMode.AlphaNum) && textPanel == KeyboardInputMode.AlphaNum &&
            charToCommit.length == 1 && (charToCommit[0].isAsciiLetter() || (charToCommit[0] in "'’" && !english!!.word.isEmpty()))) {
            handwriting.accept()
            english!!.type(charToCommit, evidence)
            refreshPunctuation()
            refreshAutoCapitalization()
            refreshSpecialFieldCandidates()
            return
        }
        if (charToCommit.length == 1 && charToCommit[0] in "'’" && textPanel == KeyboardInputMode.Quick &&
            autocorrectActive() && quick.hasActiveInput()) {
            quick.restoreComposingText(quick.getComposingText() + charToCommit)
            english?.observeQuick(quick.getComposingText(), null)
            refreshPunctuation()
            refreshSpecialFieldCandidates()
            return
        }
        val isBoundaryPunctuation = charToCommit.length == 1 && !charToCommit[0].isLetterOrDigit() && charToCommit[0] !in "_@/'’-"
        val textToCommit = resolvePunctuation(charToCommit)
        if (isBoundaryPunctuation && finishEnglishBoundary(textToCommit)) {
            refreshPredictions()
            return
        }
        // Digits/identifiers (or letters when autocorrect is off): preserve spacing after a swipe.
        if (charToCommit.length == 1 && charToCommit[0].isLetterOrDigit()) {
            english?.consumePendingSwipeSpace()
        }
        quickSwipeAutoSpaceInserted = false
        finishEnglishLiteral()
        if (quick.hasActiveInput()) quick.accept()
        handwriting.accept()
        editor.commitText(textToCommit)
        refreshPredictions()
    }

    fun onSwipeGesture(centersPx: FloatArray, pointsXyt: FloatArray) {
        if (!isSwipeAllowedForMode(textPanel)) return
        val coordinator = english ?: return
        if (queueEditorAction { onSwipeGesture(centersPx, pointsXyt) }) return
        voice.interrupt()
        suggestions.onUserTyped()
        userEditedCurrentField = true
        pendingTouch = null
        quickSwipeAutoSpaceInserted = false
        finishEnglishLiteral()
        if (quick.hasActiveInput()) quick.accept()
        handwriting.accept()
        val shiftMode = when (_shiftState.value) {
            ShiftState.CapsLock -> 2
            ShiftState.Shifted -> 1
            ShiftState.Off -> if (settings.autoCapitalizationEnabled()) 0 else 3
        }
        if (_shiftState.value == ShiftState.Shifted) {
            _shiftState.value = ShiftState.Off
            manualShift = false
        }
        coordinator.swipe(centersPx, pointsXyt, shiftMode, fromQuick = textPanel == KeyboardInputMode.Quick) {
            refreshPunctuation()
            refreshAutoCapitalization()
            refreshSpecialFieldCandidates()
        }
    }

    fun onQuickKey(char: String) {
        if (queueEditorAction { onQuickKey(char) }) return
        voice.interrupt()
        suggestions.onUserTyped()
        userEditedCurrentField = true
        val typed = if (_shiftState.value.isUppercase) char.uppercase() else char
        if (!quick.hasActiveInput() && typed.length == 1 && typed[0].isAsciiLetter()) {
            quickSwipeAutoSpaceInserted = english?.consumePendingSwipeSpace() == true
        }
        if (english?.inspectingWord == true || english?.hasSwipeCandidates == true) english.reset()
        val evidence = pendingTouch.also { pendingTouch = null }
        if (autocorrectActive(KeyboardInputMode.Quick)) english?.prepareQuickTouch(evidence)
        quick.onKey(typed)
        if (_shiftState.value == ShiftState.Shifted) {
            _shiftState.value = ShiftState.Off
            manualShift = false
        }
        if (autocorrectActive(KeyboardInputMode.Quick)) english?.observeQuick(quick.getComposingText(), evidence)
        refreshPunctuation()
        refreshAutoCapitalization()
        refreshSpecialFieldCandidates()
    }

    fun sendSpace() {
        val tableCommitsOnSpace = quick.hasActiveInput() &&
            quick.activeMethodSpec().spaceBehavior == com.madeinhk.cantonesevoicekeyboard.ime.SpaceKeyBehavior.CommitFirstCandidateOrSpace
        if (queueEditorAction { sendSpace() } || (!tableCommitsOnSpace && waitForBoundary { sendSpace() })) return
        voice.interrupt()
        suggestions.onUserTyped()
        pendingTouch = null
        if (tableCommitsOnSpace) {
            userEditedCurrentField = true
            english?.reset()
            quick.onSpace()
            refreshPunctuation()
            refreshAutoCapitalization()
            refreshSpecialFieldCandidates()
            return
        }
        if (finishEnglishBoundary(" ")) { userEditedCurrentField = true; refreshPredictions(); return }
        if (quick.hasActiveInput()) {
            userEditedCurrentField = true
            quick.onSpace()
            refreshPunctuation()
            refreshAutoCapitalization()
            refreshSpecialFieldCandidates()
        } else if (handwriting.hasActiveInput()) {
            userEditedCurrentField = true
            handwriting.onSpace()
            refreshPunctuation()
            refreshAutoCapitalization()
            refreshSpecialFieldCandidates()
        } else {
            commitText(" ")
        }
    }

    fun sendEnter() {
        if (queueEditorAction { sendEnter() } || waitForBoundary { sendEnter() }) return
        voice.interrupt()
        suggestions.onUserTyped()
        pendingTouch = null
        val delimiter = editor.enterDelimiter()
        val finished = finishEnglishBoundary(delimiter.orEmpty())
        if (quick.hasActiveInput()) quick.accept()
        handwriting.accept()
        recordActiveSpecialFieldIfAllowed(explicitSubmit = true)
        if (!finished || delimiter == null) editor.sendEnter()
        if (delimiter == null) english?.reset()
        refreshPredictions()
    }

    fun pasteClipboard() {
        flushBoundaryLiteral()
        voice.interrupt()
        finishEnglishLiteral()
        // Preserve literal Quick input; Chinese conversion requires explicit candidate selection.
        quick.accept()
        userEditedCurrentField = true
        suggestions.pasteClipboard()
        refreshPredictions()
    }

    fun recognizeHandwriting(
        strokes: List<List<com.madeinhk.cantonesevoicekeyboard.hwr.StrokePoint>>,
        canvasWidth: Float,
        canvasHeight: Float,
        pixels: ByteArray,
        width: Int,
        height: Int,
    ) {
        handwriting.recognize(strokes, canvasWidth, canvasHeight, pixels, width, height)
        refreshSpecialFieldCandidates()
    }

    fun onHandwritingStrokeStarted(startsNewCharacter: Boolean) {
        suggestions.onUserTyped()
        handwriting.onStrokeStarted(startsNewCharacter)
        refreshSpecialFieldCandidates()
    }

    fun onHandwritingCandidatePageChanged() {
        handwriting.onCandidatePageChanged()
    }

    fun selectCandidate(text: String) {
        if (activeSpecialField != null && _fieldCandidates.value.any { it.text == text }) {
            if (queueEditorAction { selectCandidate(text) }) return
            if (_shiftState.value == ShiftState.Shifted) {
                _shiftState.value = ShiftState.Off
                manualShift = false
            }
            voice.interrupt()
            suggestions.onUserTyped()
            userEditedCurrentField = true
            finishEnglishLiteral()
            if (quick.hasActiveInput()) quick.accept()
            handwriting.accept()
            val before = editor.getTextBeforeCursor(256).orEmpty()
            val after = editor.getTextAfterCursor(256).orEmpty()
            val applied = if (before.isEmpty() && after.isEmpty()) {
                editor.commitText(text)
                true
            } else {
                editor.replaceWordAtCursor(before, after, text)
            }
            if (applied && editor.isPersonalizedLearningAllowed()) {
                specialFields.record(activeSpecialField!!, text)
            }
            refreshPredictions()
            return
        }
        if (english != null &&
            (_keyboardInputMode.value == KeyboardInputMode.AlphaNum || english.inspectingWord || english.hasSwipeCandidates) &&
            !english.canSelect(text)) return
        if (_shiftState.value == ShiftState.Shifted) {
            _shiftState.value = ShiftState.Off
            manualShift = false
        }
        if (english?.hasUnifiedSuggestions == true) {
            if (_keyboardInputMode.value == KeyboardInputMode.Quick &&
                !english.inspectingWord &&
                !english.hasSwipeCandidates &&
                !quick.canSelectJoined(text)) return
        }
        if (queueEditorAction { selectCandidate(text) }) return
        voice.interrupt()
        suggestions.onUserTyped()
        userEditedCurrentField = true
        if (english?.canSelect(text) == true &&
            (english.inspectingWord || english.hasSwipeCandidates || textPanel == KeyboardInputMode.AlphaNum || quick.candidates.value.none { it.text == text })) {
            val wasQuick = english.quick
            english.finish(selected = text)
            if (wasQuick) quick.completeExternalCommit()
            refreshPredictions()
            return
        }
        english?.reset()
        if (_keyboardInputMode.value == KeyboardInputMode.Quick) {
            val removeSwipeAutoSpace = quickSwipeAutoSpaceInserted && text.any { it.code > 0x7F }
            quickSwipeAutoSpaceInserted = false
            quick.selectCandidate(text)
            if (removeSwipeAutoSpace) {
                editor.replaceTextBeforeCursor(" $text", text)
            }
            if (quick.hasActiveInput() && autocorrectActive(KeyboardInputMode.Quick))
                english?.observeQuick(quick.getComposingText(), null)
        } else {
            quickSwipeAutoSpaceInserted = false
            handwriting.selectCandidate(text)
        }
        refreshPunctuation()
        refreshSpecialFieldCandidates()
    }

    fun selectHandwritingCandidate(text: String) = selectCandidate(text)

    fun onSystemSubtypeSelected(subtypeId: Int) {
        val enabled = settings.enabledLayouts()
        KeyboardSubtypes.tableMethodId(subtypeId, enabled)?.let { methodId ->
            selectTableMethod(methodId)
            return
        }
        val mode = KeyboardSubtypes.mode(subtypeId, enabled) ?: return
        selectKeyboardInputMode(mode)
    }

    private fun applyTableMethod(methodId: String) {
        val spec = com.madeinhk.cantonesevoicekeyboard.ime.InputMethodRegistry.findById(methodId) ?: return
        val tableId = if (spec.id == KeyboardSettings.LAYOUT_QUICK) settings.quickVersion() else spec.defaultTableId
        quick.setMethodSpec(spec, tableId)
        _activeTableMethodId.value = spec.id
        refreshSwipeEnabled()
    }

    fun selectTableMethod(methodId: String) {
        applyTableMethod(methodId)
        selectKeyboardInputMode(KeyboardInputMode.Quick)
    }

    fun selectKeyboardInputMode(mode: KeyboardInputMode) {
        flushBoundaryLiteral()
        voice.interrupt()
        manualShift = false
        // Returning from a temporary symbol panel doesn't end the language's word.
        if (mode == _keyboardInputMode.value && mode == textPanel) {
            lastUserSelectedLayout = mode
            refreshPredictions()
            return
        }
        finishEnglishLiteral()
        quick.accept()
        handwriting.accept()
        lastUserSelectedLayout = mode
        _keyboardInputMode.value = mode
        textPanel = mode
        refreshSwipeEnabled()
        refreshPredictions()
    }

    fun onAutofillTapped() = suggestions.onAutofillTapped()

    private fun inferAppLocaleMode(info: EditorInfo?, enabled: Set<String>): KeyboardInputMode? {
        val hintLocale = if (Build.VERSION.SDK_INT >= 24) {
            info?.hintLocales?.takeIf { !it.isEmpty }?.get(0)
        } else null

        val appLocale = if (hintLocale != null) {
            hintLocale
        } else if (Build.VERSION.SDK_INT >= 33 && context != null && !info?.packageName.isNullOrEmpty()) {
            try {
                val localeManager = context.getSystemService(android.app.LocaleManager::class.java)
                localeManager?.getApplicationLocales(info.packageName)?.takeIf { !it.isEmpty }?.get(0)
            } catch (_: SecurityException) {
                null
            }
        } else null

        val lang = appLocale?.language?.lowercase(java.util.Locale.ROOT) ?: return null
        return when {
            lang == "en" && enabled.contains(KeyboardSettings.LAYOUT_ENGLISH) -> KeyboardInputMode.AlphaNum
            (lang == "zh" || lang == "yue") -> when {
                com.madeinhk.cantonesevoicekeyboard.ime.InputMethodRegistry
                    .allTableMethods().any { it.id in enabled } -> KeyboardInputMode.Quick
                enabled.contains(KeyboardSettings.LAYOUT_HANDWRITING) -> KeyboardInputMode.Handwriting
                else -> null
            }
            else -> null
        }
    }

    private fun updateEditorPresentation(info: EditorInfo?) {
        editorAllowsEnglish = englishAllowed(info?.inputType)
        activeSpecialField = specialFieldKindFor(info?.inputType)
        _emailBottomRow.value = activeSpecialField == SpecialFieldKind.Email
        _numPadVariant.value = numPadVariantFor(info)
        _keyboardAction.value = keyboardActionFor(info)
        val targetMode = keyboardInputModeFor(info)
        if (targetMode == KeyboardInputMode.Number || targetMode == KeyboardInputMode.AlphaNum) {
            _keyboardInputMode.value = targetMode
        } else {
            val enabledLayouts = settings.enabledLayouts()
            val localeInferred = inferAppLocaleMode(info, enabledLayouts)
            val selected = lastUserSelectedLayout ?: localeInferred
            if (selected != null && isLayoutSupported(selected, enabledLayouts)) {
                _keyboardInputMode.value = selected
            } else {
                _keyboardInputMode.value = defaultInputMode(enabledLayouts)
            }
        }
        textPanel = _keyboardInputMode.value
        ensureValidTableMethod(settings.enabledLayouts())
        refreshSwipeEnabled()
    }

    private fun finishSession(releaseModel: Boolean) {
        english?.flushAutocorrectEpisodes()
        AutocorrectTelemetryStore.flushIfOnWifi(context)
        SwipeTelemetryStore.flushIfOnWifi(context)
        quick.discard()
        voice.finish(releaseModel, inputViewSession)
        handwriting.finish(releaseModel, inputViewSession)
    }

    private fun advanceSession(): Long {
        inputViewSession++
        _handwritingSession.value++
        return inputViewSession
    }

    init {
        handwriting.onCharacterCommitted = {
            userEditedCurrentField = true
            refreshPunctuation()
            refreshAutoCapitalization()
            refreshSpecialFieldCandidates()
        }
    }
}
