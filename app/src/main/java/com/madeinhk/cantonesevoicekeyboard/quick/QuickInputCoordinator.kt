package com.madeinhk.cantonesevoicekeyboard.quick

import android.content.Context
import com.madeinhk.cantonesevoicekeyboard.KeyboardEditor
import com.madeinhk.cantonesevoicekeyboard.ime.QuickMethodSpec
import com.madeinhk.cantonesevoicekeyboard.ime.SpaceKeyBehavior
import com.madeinhk.cantonesevoicekeyboard.ime.TableInputMethodSpec
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop

internal data class QuickSuggestionInput(
    val id: Long,
    val code: String,
    val version: Int,
    val left: String,
    val right: String,
    val rawLeft: String = left,
    val rawRight: String = right,
)

internal class QuickInputCoordinator(
    private val engineLoader: () -> QuickCandidateEngine?,
    private val editor: KeyboardEditor,
    initialVersion: Int = 3,
    private val scope: CoroutineScope? = null,
    private val lookupDispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    private val personalization: QuickPersonalization? = null,
    initialSpec: TableInputMethodSpec = QuickMethodSpec,
) : AutoCloseable {
    companion object {
        // Match the native engine's maximum so next-word candidates can be paged.
        private const val PREDICTION_LIMIT = 100
    }

    constructor(
        context: Context,
        editor: KeyboardEditor,
        initialVersion: Int = 3,
    ) : this(
        engineLoader = { NativeQuickEngine.load(context) },
        editor = editor,
        initialVersion = initialVersion,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        personalization = QuickPersonalizationStore.get(context),
    )

    private var engine: QuickCandidateEngine? = null
    private val engineLock = Any()
    private var closed = false
    private var requestId = 0L
    private var pending: Job? = null
    private var methodSpec: TableInputMethodSpec = initialSpec
    private var currentVersion = initialVersion
    private var composingText = ""
    private var candidatesForCode: String? = null
    private var candidateCodeLength = 0
    private val _candidates = MutableStateFlow<List<QuickCandidate>>(emptyList())
    val candidates = _candidates.asStateFlow()
    private val _joinedCandidates = MutableStateFlow<List<QuickCandidate>>(emptyList())
    val joinedCandidates = _joinedCandidates.asStateFlow()
    var onCandidateRequest: ((QuickSuggestionInput) -> Unit)? = null
    var onSuggestionsInvalidated: (() -> Unit)? = null
    var isCandidateRequestActive: ((Long) -> Boolean)? = null
    private var displayedRequest: Long? = null
    private var joinedInput: QuickSuggestionInput? = null
    var canRefreshPersonalization: () -> Boolean = { true }
    var outputTransform: (String) -> String = { it }
    var contextToTraditional: (String) -> String = { it }
    private fun transformTexts(texts: List<String>): List<String> =
        texts.map(outputTransform).distinct()
    fun invalidateSuggestions() {
        joinedInput = null
        refreshCandidates()
    }
    init {
        if (personalization != null && scope != null) scope.launch {
            personalization.changes.drop(1).collect {
                if (canRefreshPersonalization()) { joinedInput = null; refreshCandidates() }
            }
        }
    }
    fun canSelectJoined(text: String) = displayedRequest == requestId && _joinedCandidates.value.any { it.text == text }
    /** Committed-word inspection owns the row until composition/predictions resume. */
    fun publishCursorCandidates(words: List<QuickCandidate>) {
        if (closed || hasActiveInput()) return
        ++requestId
        pending?.cancel(); pending = null
        displayedRequest = null
        _joinedCandidates.value = words
    }
    fun publishLiteral(input: QuickSuggestionInput) {
        if (closed || requestId != input.id || composingText != input.code || currentVersion != input.version) return
        // Do not mark Chinese coverage complete until the native preview arrives.
        displayedRequest = input.id
        _joinedCandidates.value = listOf(QuickCandidate(input.code, 0))
    }
    fun publishJoined(input: QuickSuggestionInput, result: com.madeinhk.cantonesevoicekeyboard.english.JoinedSuggestions) {
        if (closed || requestId != input.id || composingText != input.code || currentVersion != input.version) return
        // The Chinese and display lists overlap. Convert each label only once per publication.
        val converted = HashMap<String, String>()
        fun convert(texts: List<String>) = texts.map { converted.getOrPut(it) { outputTransform(it) } }.distinct()
        _candidates.value = convert(personalized(input.version, input.code, input.left, result.chinese))
            .mapIndexed { i, text -> QuickCandidate(text, i) }
        candidatesForCode = input.code
        candidateCodeLength = result.codeLength
        displayedRequest = input.id
        _joinedCandidates.value = convert(personalized(input.version, input.code, input.left, result.display))
            .mapIndexed { i, text -> QuickCandidate(text, i) }
    }

    fun setMethodSpec(spec: TableInputMethodSpec, tableId: Int = spec.defaultTableId) {
        require(spec.supportsTableId(tableId)) { "Unsupported table ID $tableId for method ${spec.id}" }
        if (methodSpec.id != spec.id || currentVersion != tableId) {
            accept()
            methodSpec = spec
            currentVersion = tableId
            refreshCandidates()
        }
    }

    fun activeMethodSpec(): TableInputMethodSpec = methodSpec

    fun setVersion(version: Int) {
        require(methodSpec.supportsTableId(version)) { "Unsupported table ID $version for method ${methodSpec.id}" }
        if (currentVersion != version) { currentVersion = version; refreshCandidates() }
    }

    private fun backend(): QuickCandidateEngine? = synchronized(engineLock) {
        if (closed) null else engine ?: engineLoader().also { engine = it }
    }

    fun hasActiveInput(): Boolean = composingText.isNotEmpty()

    fun getComposingText(): String = composingText

    fun hasChineseCodeMatch(): Boolean = composingText.length <= methodSpec.maxSingleCharCodeLength &&
        (candidatesForCode != composingText || _candidates.value.any { candidate -> candidate.text.any { it.code > 127 } })

    /** Called on the English worker, sharing the same native NN instead of loading a second copy. */
    fun englishContextHandle(): Long = (backend() as? NativeQuickEngine)?.englishContextHandle() ?: 0L

    fun completeExternalCommit() { clearComposingState(); refreshCandidates() }

    fun restoreComposingText(text: String) {
        composingText = text
        editor.setComposingText(text)
        refreshCandidates()
    }

    fun onKey(char: String) {
        if (!methodSpec.acceptsKey(char)) {
            accept()
            editor.commitText(char)
            return
        }
        composingText += char
        editor.setComposingText(composingText)
        refreshCandidates()
    }

    private fun personalized(version: Int, code: String, left: String, texts: List<String>): List<String> =
        if (editor.isPersonalizedLearningAllowed()) personalization?.rank(version, code, left, texts) ?: texts else texts

    private fun personalized(result: LookupResult, code: String, version: Int): List<QuickCandidate> =
        transformTexts(personalized(version, code, result.left, result.candidates.map { it.text }))
            .mapIndexed { i, text -> QuickCandidate(text, i) }

    fun selectCandidate(text: String) {
        val valid = if (onCandidateRequest != null) canSelectJoined(text)
            else candidatesForCode == composingText && _candidates.value.any { it.text == text }
        val learningCode = composingText.take(candidateCodeLength).takeIf { it.isNotEmpty() }
        val learningLeft = joinedInput?.left ?: editor.getTextBeforeCursor(composingText.length + 512).orEmpty().removeSuffix(composingText)
        // Keep adjacent English words separate when inserting a whole-word prediction.
        fun wordChar(c: Char?) = c != null && (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9')
        val prediction = !hasActiveInput()
        val prefix = if (prediction && wordChar(text.firstOrNull()) &&
            wordChar(editor.getTextBeforeCursor(1)?.lastOrNull())) " " else ""
        val suffix = if (prediction && wordChar(text.lastOrNull()) &&
            wordChar(editor.getTextAfterCursor(1)?.firstOrNull())) " " else ""
        val remainder = if (!prediction && candidatesForCode == composingText &&
            _candidates.value.any { it.text == text }) composingText.drop(candidateCodeLength) else ""
        editor.commitText(prefix + text + suffix)
        if (valid && editor.isPersonalizedLearningAllowed()) personalization?.record(currentVersion, learningCode, text, learningLeft)
        clearComposingState()
        if (remainder.isNotEmpty()) {
            composingText = remainder
            editor.setComposingText(remainder)
        }
        refreshCandidates()
    }

    fun onSpace() {
        if (composingText.isNotEmpty()) {
            when (methodSpec.spaceBehavior) {
                SpaceKeyBehavior.CommitLiteralWithSpace -> {
                    // Typing English: commits raw typed English text plus space
                    editor.commitText("$composingText ")
                    clearComposingState()
                    refreshCandidates()
                }
                SpaceKeyBehavior.CommitFirstCandidateOrSpace -> {
                    val top = if (onCandidateRequest != null) {
                        _joinedCandidates.value.firstOrNull()?.text
                    } else {
                        _candidates.value.firstOrNull()?.text
                    }
                    if (top != null) {
                        selectCandidate(top)
                    } else {
                        editor.commitText("$composingText ")
                        clearComposingState()
                        refreshCandidates()
                    }
                }
            }
        } else {
            editor.commitText(" ")
            refreshCandidates()
        }
    }

    fun refreshPredictions() { if (!hasActiveInput()) refreshCandidates() }

    fun getPredictions(left: String, right: String, limit: Int = PREDICTION_LIMIT): List<QuickCandidate> = runCatching {
        if (left.isBlank()) return emptyList()
        val normLeft = contextToTraditional(left)
        val normRight = contextToTraditional(right)
        backend()?.predictions(normLeft, normRight, limit).orEmpty()
            .map { outputTransform(it.text) }
            .distinct()
            .mapIndexed { i, text -> QuickCandidate(text, i) }
    }.onFailure { Log.e("QuickInputCoordinator", "Quick prediction failed", it) }.getOrDefault(emptyList())

    fun onDelete(): Boolean {
        if (composingText.isNotEmpty()) {
            composingText = composingText.dropLast(1)
            if (composingText.isNotEmpty()) {
                editor.setComposingText(composingText)
                refreshCandidates()
            } else {
                editor.setComposingText("")
                editor.finishComposingText()
                clearComposingState()
                refreshCandidates()
            }
            return true
        }
        return false
    }

    fun discard() {
        _joinedCandidates.value = emptyList()
        if (composingText.isNotEmpty()) {
            editor.setComposingText("")
            editor.finishComposingText()
        }
        clearComposingState()
    }

    fun accept() {
        if (composingText.isNotEmpty()) {
            editor.commitText(composingText)
            clearComposingState()
        }
    }

    private fun refreshCandidates() {
        val code = composingText
        val version = currentVersion
        val before = if (onCandidateRequest != null) editor.getTextBeforeCursor(code.length + 512).orEmpty() else ""
        val after = if (onCandidateRequest != null) editor.getTextAfterCursor(256).orEmpty() else ""
        val previous = joinedInput
        if (onCandidateRequest != null && previous != null && previous.code == code && previous.version == version &&
            previous.rawLeft == before.removeSuffix(code) && previous.rawRight == after &&
            (displayedRequest == requestId || isCandidateRequestActive?.invoke(previous.id) == true)) return
        pending?.cancel()
        val id = ++requestId
        onCandidateRequest?.let { request ->
            candidatesForCode = null
            displayedRequest = null
            if (!closed) {
                val leftBefore = before.removeSuffix(code)
                if (code.isEmpty() && leftBefore.isBlank()) {
                    joinedInput = null
                    _candidates.value = emptyList()
                    _joinedCandidates.value = emptyList()
                    return
                }
                val input = QuickSuggestionInput(
                    id,
                    code,
                    version,
                    previous?.takeIf { it.rawLeft == leftBefore }?.left ?: contextToTraditional(leftBefore),
                    previous?.takeIf { it.rawRight == after }?.right ?: contextToTraditional(after),
                    leftBefore,
                    after,
                )
                joinedInput = input
                request(input)
            }
            return
        }
        _candidates.value = emptyList()
        candidatesForCode = null
        if (closed) return
        val lookup = candidateLookup(code, version)
        if (scope == null) {
            val result = lookup()
            _candidates.value = personalized(result, code, version)
            candidateCodeLength = result.codeLength
            candidatesForCode = code
            return
        }
        val previewLookup = if (code.length in 1..methodSpec.maxSingleCharCodeLength) candidateLookup(code, version, preview = true) else null
        pending = scope.launch {
            if (previewLookup != null) {
                val preview = withContext(lookupDispatcher) { previewLookup() }
                if (!closed && requestId == id && composingText == code && currentVersion == version && preview.candidates.isNotEmpty()) {
                    _candidates.value = personalized(preview, code, version)
                    candidateCodeLength = preview.codeLength
                    candidatesForCode = code
                }
            }
            val result = withContext(lookupDispatcher) { lookup() }
            if (!closed && requestId == id && composingText == code && currentVersion == version) {
                _candidates.value = personalized(result, code, version)
                candidateCodeLength = result.codeLength
                candidatesForCode = code
            }
        }
    }

    private data class LookupResult(val candidates: List<QuickCandidate>, val codeLength: Int, val left: String)

    private fun candidateLookup(code: String, version: Int, preview: Boolean = false): () -> LookupResult {
        // InputConnection includes the composing code before the cursor.
        val before = editor.getTextBeforeCursor(code.length + 512).orEmpty()
        val left = contextToTraditional(before.removeSuffix(code))
        val right = contextToTraditional(editor.getTextAfterCursor(256).orEmpty())
        val lookupCode = code
        if (lookupCode.isEmpty() && left.isBlank()) {
            return { LookupResult(emptyList(), 0, left) }
        }
        return {
            runCatching {
                backend()?.let {
                    val words = if (preview) it.previewCandidates(version, lookupCode, left, right)
                        else if (code.isEmpty()) it.predictions(left, right, PREDICTION_LIMIT)
                        else it.candidates(version, lookupCode, left, right)
                    LookupResult(words, lookupCode.length, left)
                } ?: LookupResult(emptyList(), lookupCode.length, left)
            }.onFailure {
                Log.e("QuickInputCoordinator", "Quick inference failed", it)
            }.getOrDefault(LookupResult(emptyList(), lookupCode.length, left))
        }
    }

    private fun clearComposingState() {
        onSuggestionsInvalidated?.invoke()
        displayedRequest = null
        joinedInput = null
        pending?.cancel()
        ++requestId
        composingText = ""
        candidatesForCode = null
        candidateCodeLength = 0
        _candidates.value = emptyList()
    }

    override fun close() {
        discard()
        clearComposingState()
        scope?.cancel()
        synchronized(engineLock) { closed = true; engine?.close(); engine = null }
    }
}
