package com.madeinhk.cantonesevoicekeyboard.english

import android.text.InputType
import com.madeinhk.cantonesevoicekeyboard.KeyboardEditor
import com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate
import com.madeinhk.cantonesevoicekeyboard.quick.QuickInputCoordinator
import com.madeinhk.cantonesevoicekeyboard.quick.QuickSuggestionInput
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** English owns composition only on the English layout. Quick supplies its own literal word. */
internal class EnglishInputCoordinator(
    private val editor: KeyboardEditor,
    private val loader: () -> EnglishCandidateEngine?,
    val scope: CoroutineScope,
    private val worker: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    private val onError: (Throwable) -> Unit = {},
    val sharedSuggestions: Boolean = false,
    val unifiedEngine: UnifiedSuggestionEngine? = null,
    private val boundaryWorker: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    private val previewWorker: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    private val memory: UserAutocorrectMemory? = null,
) : AutoCloseable {
    private var engine: EnglishCandidateEngine? = null
    private var request = 0L
    private var pending: Deferred<EnglishPrediction?>? = null
    private var nextWordsJob: Job? = null
    private var nativeRequest: SuggestionRequest? = null
    private var previewRequest: SuggestionRequest? = null
    private var previewJob: Deferred<JoinedSuggestions?>? = null
    private var candidateRequest: Long? = null
    private var joinedQuick: QuickInputCoordinator? = null
    private var quickSnapshot: QuickSuggestionInput? = null
    var quickEnglishEnabled: () -> Boolean = { true }
    var autoCapitalizationEnabled: () -> Boolean = { true }
    val hasUnifiedSuggestions get() = unifiedEngine != null

    private data class CursorWord(val before: String, val after: String, val cursor: Int,
                                  val left: String, val right: String)
    private var cursorWord: CursorWord? = null
    private val _cursorWordActive = MutableStateFlow(false)
    val cursorWordActive = _cursorWordActive.asStateFlow()
    val inspectingWord get() = cursorWord != null
    var onCursorCandidates: (List<HandwritingCandidate>) -> Unit = {}

    private var resultWord: String? = null
    private var prediction = EnglishPrediction()
    private var apostropheBase: Pair<String, EnglishPrediction>? = null
    private var centers = FloatArray(0)
    private val taps = mutableListOf<EnglishTouchEvidence?>()
    private var pendingQuickTouch: EnglishTouchEvidence? = null
    private var suppress = false
    private var safeStart = true
    private var closed = false
    var onContextRevised: () -> Unit = {}
    var onAutocorrectEpisode: (AutocorrectEpisode) -> Unit = {}
    var onSwipeEpisode: (SwipeEpisode) -> Unit = {}
    internal val editTracker = AutocorrectEditTracker { episode ->
        if (episode.signal in REPAIR_UNLEARN_SIGNALS &&
            !episode.typed.equals(episode.target, ignoreCase = true)
        ) {
            memory?.recordSelection(episode.typed, episode.target)
        }
        onAutocorrectEpisode(episode)
    }
    internal val swipeTracker = SwipeEditTracker { onSwipeEpisode(it) }
    private val contextWindow = ContextRevisionWindow(
        editor, { engine }, scope, worker,
        { !closed && word.isEmpty() },
        { undo = null; onContextRevised() },
        onWordRevised = { orig, fixed -> editTracker.onDelayedBoundaryCorrection(orig, fixed) },
        onUndoRevision = { orig, fixed -> editTracker.onUndo(orig, fixed) },
    )
    var word = ""
        private set
    var quick = false
        private set
    private data class Undo(val original: String, val committed: String, val quick: Boolean, val cursor: Int?)
    private var undo: Undo? = null
    private data class SwipeCommit(val prefixSpace: String, val word: String, val cursor: Int?)
    private data class SwipeTrailingSpace(val word: String, val cursor: Int?)
    private var swipeCommit: SwipeCommit? = null
    private var pendingSwipeSpace: SwipeTrailingSpace? = null
    val hasSwipeCandidates get() = swipeCommit != null
    private var pendingBoundaryCursor: Int? = null
    private val _candidates = MutableStateFlow<List<HandwritingCandidate>>(emptyList())
    val candidates = _candidates.asStateFlow()

    fun prepareQuickTouch(evidence: EnglishTouchEvidence?) {
        pendingQuickTouch = evidence
    }

    fun attachQuick(quick: QuickInputCoordinator) {
        if (unifiedEngine == null) return
        joinedQuick = quick
        quick.isCandidateRequestActive = { id -> this.quick && quickSnapshot?.id == id && pending?.isCancelled == false }
        quick.onSuggestionsInvalidated = { cancelSuggestionWork(); ++request }
        quick.onCandidateRequest = { input ->
            quickSnapshot = input
            this.quick = true
            if (input.code.isNotEmpty()) {
                contextWindow.onTyping()
                undo = null
                if (word.isEmpty()) safeStart = safeWordStart(input.left)
            }
            val evidence = pendingQuickTouch.also { pendingQuickTouch = null }
            update(input.code, evidence)
        }
    }

    private fun cancelSuggestionWork() {
        previewRequest?.cancel(); previewRequest = null
        previewJob?.cancel(); previewJob = null
        nativeRequest?.cancel(); nativeRequest = null
        nextWordsJob?.cancel(); nextWordsJob = null
        pending?.cancel(); pending = null
    }

    private fun startUnifiedLookup(text: String, left: String, right: String,
        input: QuickSuggestionInput? = null) {
        val backend = unifiedEngine ?: return
        cancelSuggestionWork()
        if (closed) return
        val id = ++request
        candidateRequest = if (text.isNotEmpty()) id else null
        resultWord = null; prediction = EnglishPrediction()
        val allowEnglish = if (input != null) quickEnglishEnabled() && eligible() else eligible()
        if (text.isNotEmpty()) {
            _candidates.value = if (input == null || allowEnglish) listOf(HandwritingCandidate(text, 0)) else emptyList()
            if (input != null && allowEnglish) joinedQuick?.publishLiteral(input)
        }
        val token = backend.newRequest()
        nativeRequest = token
        val geometry = centers.copyOf()
        val points = FloatArray(text.length * 2) { Float.NaN }
        taps.forEachIndexed { i, tap ->
            if (i < text.length) tap?.let { points[i * 2] = it.x; points[i * 2 + 1] = it.y }
        }
        var joined: JoinedSuggestions? = null
        val lookup = scope.async(worker) {
            try {
                token.ensureActive()
                val result = backend.compose(token, input?.version ?: 0, text, left, right, allowEnglish, geometry, points)
                token.ensureActive()
                joined = result
                result.english
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { token.ensureActive(); onError(error); null }
            finally { token.close() }
        }
        pending = lookup
        // A queued lookup may be cancelled before entering its body/finally.
        lookup.invokeOnCompletion { token.close() }
        if (text.isNotEmpty() && backend.supportsPreview && !lookup.isCompleted) {
            val previewToken = backend.newRequest()
            previewRequest = previewToken
            val preview = scope.async(previewWorker) {
                try {
                    previewToken.ensureActive()
                    backend.preview(previewToken, input?.version ?: 0, text, left, right, allowEnglish, geometry, points)
                        .also { previewToken.ensureActive() }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { previewToken.ensureActive(); onError(error); null }
                finally { previewToken.close() }
            }
            previewJob = preview
            preview.invokeOnCompletion { previewToken.close() }
            scope.launch {
                val result = preview.await() ?: return@launch
                if (closed || request != id || word != text || lookup.isCompleted) return@launch
                publishUnified(id, text, result.english, result, input)
            }
        }
        scope.launch {
            val result = lookup.await()
            if (closed || request != id || word != text) return@launch
            val combined = joined ?: JoinedSuggestions(
                display = if (input != null && !allowEnglish) emptyList() else listOf(text).filter(String::isNotEmpty),
                codeLength = text.length,
            )
            publishUnified(id, text, result ?: EnglishPrediction(), combined, input)
        }
    }

    private fun publishUnified(id: Long, text: String, result: EnglishPrediction,
        combined: JoinedSuggestions, input: QuickSuggestionInput?) {
            resultWord = text; prediction = result
            if (input != null) joinedQuick?.publishJoined(input, combined)
            val words = if (text.isEmpty()) {
                if (input == null) combined.display else emptyList()
            } else
                listOf(text) + result.candidates.map { caseWord(it.word, text) }.filter { it != text }.distinct().take(8)
            candidateRequest = id
            _candidates.value = words.mapIndexed { i, candidate -> HandwritingCandidate(candidate, i) }
    }

    fun reloadBackend() {
        reset()
        scope.launch(worker) { (engine as? AutoCloseable)?.close(); engine=null }
    }
    fun boundaryPending() = word.isNotEmpty() && resultWord != word && pending != null
    fun needsBoundaryTransaction()=!(hasUnifiedSuggestions && quick && !quickEnglishEnabled()) &&
        engine?.supportsAutomaticCorrection!=false &&
        (boundaryPending() || (word.isNotEmpty() && engine?.supportsContextRevision==true))
    suspend fun settleContextRevision()=contextWindow.settle()
    fun cancelBoundaryCorrection() {
        if (!boundaryPending()) return
        cancelSuggestionWork();prediction=EnglishPrediction(reason="boundary_cancelled");resultWord=word
    }
    suspend fun settleBoundary() {
        val id=request;val text=word
        val backend = unifiedEngine
        if (boundaryPending() && pending?.isCompleted == false && eligible() &&
            backend?.supportsIndependentBoundary == true) {
            // Space needs only the English decision, not Chinese search or bilingual ranking.
            // Cancel that work and use its independent native state and worker.
            val left = quickSnapshot?.takeIf { quick && it.code == text }?.left
                ?: editor.getTextBeforeCursor(512).orEmpty().removeSuffix(text)
            val geometry = centers.copyOf()
            val points = FloatArray(text.length * 2) { Float.NaN }
            taps.forEachIndexed { i, tap ->
                if (i < text.length) tap?.let { points[i * 2] = it.x; points[i * 2 + 1] = it.y }
            }
            cancelSuggestionWork()
            val token = backend.newRequest()
            nativeRequest = token
            val lookup = scope.async(boundaryWorker) {
                try {
                    token.ensureActive()
                    backend.boundary(token, text, left, geometry, points).also { token.ensureActive() }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { token.ensureActive(); onError(error); null }
                finally { token.close() }
            }
            pending = lookup
            lookup.invokeOnCompletion { token.close() }
        }
        val result=withTimeoutOrNull(40L) { pending?.await() }
        if(id!=request || text!=word) return
        if(result!=null) { prediction=result;resultWord=text }
        else {
            cancelSuggestionWork()
            // A timed-out decoder must not rewrite text after the boundary.
            resultWord=text;prediction=EnglishPrediction(reason="boundary_timeout")
        }
    }


    fun type(letter: String, evidence: EnglishTouchEvidence?) {
        if (inspectingWord) reset()
        contextWindow.onTyping()
        undo = null
        if (word.isEmpty() && letter.length == 1 && letter[0].isAsciiLetter()) {
            consumePendingSwipeSpace()
        } else {
            swipeCommit = null
            pendingSwipeSpace = null
        }
        if (word.isEmpty()) {
            val selection = editor.cursorSelection()
            if (selection == null || selection.first == selection.second) {
                val before = editor.getTextBeforeCursor(64).orEmpty()
                val existingWord = extractWordBeforeCursor(before)
                if (existingWord.isNotEmpty()) {
                    val preceding = before.dropLast(existingWord.length)
                    if (safeWordStart(preceding)) {
                        safeStart = true
                        quick = false
                        val fullWord = existingWord + letter
                        if (editor.restoreComposingText(existingWord.length, fullWord)) {
                            taps.clear()
                            repeat(existingWord.length) { taps += null }
                            update(fullWord, evidence)
                            return
                        }
                    }
                }
            }
            safeStart = safeWordStart(editor.getTextBeforeCursor(256).orEmpty())
        }
        quick = false
        editor.setComposingText(word + letter)
        update(word + letter, evidence)
    }

    fun observeQuick(text: String, evidence: EnglishTouchEvidence?) {
        if (inspectingWord) reset()
        contextWindow.onTyping()
        undo = null
        swipeCommit = null
        if (word.isEmpty()) {
            val preceding = editor.getTextBeforeCursor(text.length + 256).orEmpty().removeSuffix(text)
            safeStart = safeWordStart(preceding)
        }
        if (hasUnifiedSuggestions && quick && word == text) {
            // Quick already scheduled this editor snapshot. Keep the tap without
            // launching the same shared-model request again.
            evidence?.let {
                if (!centers.contentEquals(it.centers)) { taps.fill(null); centers = it.centers.copyOf() }
                if (taps.isNotEmpty()) taps[taps.lastIndex] = it
            }
            return
        }
        quick = true
        update(text, evidence)
    }

    private fun update(text: String, evidence: EnglishTouchEvidence?) {
        cursorWord = null
        _cursorWordActive.value = false
        val old = word
        apostropheBase = if (text.length == old.length + 1 && text.startsWith(old) &&
            text.last() in "'’" && resultWord == old) old to prediction else null
        if (text != old) suppress = false
        if (text.startsWith(old) && text.length == old.length + 1) taps += evidence
        else if (old.startsWith(text)) while (taps.size > text.length) taps.removeAt(taps.lastIndex)
        else { taps.clear(); repeat(text.length) { taps += null } }
        evidence?.let {
            if (!centers.contentEquals(it.centers)) {
                // A new layout/size invalidates prior samples; retain this event's own snapshot.
                for (i in 0 until taps.lastIndex) taps[i] = null
                centers = it.centers.copyOf()
            }
        }
        word = text
        refresh()
    }

    private fun refresh() {
        if (unifiedEngine != null) {
            val input = quickSnapshot?.takeIf { quick && it.code == word }
            val before = editor.getTextBeforeCursor(512).orEmpty()
            startUnifiedLookup(word, input?.left ?: before.removeSuffix(word),
                input?.right ?: editor.getTextAfterCursor(256).orEmpty(), input)
            return
        }
        cancelSuggestionWork(); val id = ++request
        resultWord = null; prediction = EnglishPrediction()
        _candidates.value = if (eligible()) listOf(HandwritingCandidate(word, 0)) else emptyList()
        if (!eligible() || closed) return
        val text = word
        val geometry = centers.copyOf()
        val before = editor.getTextBeforeCursor(512).orEmpty()
        val left = before.removeSuffix(text)
        val right = editor.getTextAfterCursor(256).orEmpty()
        val points = FloatArray(text.length * 2) { Float.NaN }
        taps.forEachIndexed { i, tap -> tap?.let { points[i*2] = it.x; points[i*2+1] = it.y } }
        val lookup = scope.async(worker) {
            runCatching {
                if (engine == null) engine = loader()
                engine?.predictObserved(text, geometry, points, left, right)
            }.onFailure(onError).getOrNull()
        }
        pending = lookup
        scope.launch {
            val result = lookup.await()
            if (closed || id != request || word != text) return@launch
            resultWord = text; prediction = result ?: EnglishPrediction()
            val alternatives = result?.candidates.orEmpty().map { caseWord(it.word, text) }
                .filter { it != text }.distinct().take(8)
            _candidates.value = (listOf(text) + alternatives).mapIndexed { i, candidate -> HandwritingCandidate(candidate, i) }
        }
    }

    /** Rank a single bilingual pool with the same shared model used by Quick. */
    suspend fun rankCandidates(candidates: List<String>): List<String> {
        val text = word
        val left = editor.getTextBeforeCursor(512).orEmpty().removeSuffix(text)
        val right = editor.getTextAfterCursor(256).orEmpty()
        return withContext(worker) {
            runCatching {
                if (engine == null) engine = loader()
                engine?.rankCandidates(left, right, candidates, text) ?: candidates
            }.onFailure(onError).getOrDefault(candidates)
        }
    }

    private fun automaticWord(fixed: String, typed: String): String {
        val cased = caseWord(fixed, typed)
        return if (!autoCapitalizationEnabled() && typed.firstOrNull()?.isLowerCase() == true &&
            cased.drop(1).none { it.isUpperCase() })
            cased.replaceFirstChar { it.lowercaseChar() } else cased
    }

    private fun eligible() = safeStart && word.length in 1..64 && word.any { it.isAsciiLetter() } &&
        word.all { it.isAsciiLetter() || it == '\'' || it == '’' } &&
        (word == word.lowercase(Locale.ROOT) || word == word.uppercase(Locale.ROOT) ||
            word.drop(1) == word.drop(1).lowercase(Locale.ROOT))

    private fun activeSwipeCommit(): SwipeCommit? {
        val record = swipeCommit ?: return null
        val selection = editor.cursorSelection()
        if (selection != null && (selection.first != selection.second ||
                (record.cursor != null && record.cursor != selection.first))) {
            swipeCommit = null
            return null
        }
        val expected = record.prefixSpace + record.word
        if (!editor.getTextBeforeCursor(expected.length).orEmpty().endsWith(expected)) {
            swipeCommit = null
            return null
        }
        return record
    }

    private fun activeSwipeTrailingSpace(): SwipeTrailingSpace? {
        val record = pendingSwipeSpace ?: return null
        val selection = editor.cursorSelection()
        if (selection != null && (selection.first != selection.second ||
                (record.cursor != null && record.cursor != selection.first))) {
            pendingSwipeSpace = null
            return null
        }
        if (!editor.getTextBeforeCursor(record.word.length).orEmpty().endsWith(record.word)) {
            pendingSwipeSpace = null
            return null
        }
        return record
    }

    /**
     * When the user switches from swipe to tap-typing a new word, insert a separating space
     * if the previous swipe commit (or swipe candidate replacement) still sits immediately
     * before the cursor with no trailing whitespace.
     */
    fun consumePendingSwipeSpace(): Boolean {
        val hadSwipeCandidates = swipeCommit != null
        val activeSwipe = activeSwipeCommit()
        val activeTrailing = if (activeSwipe == null) activeSwipeTrailingSpace() else null
        swipeCommit = null
        pendingSwipeSpace = null
        if (hadSwipeCandidates) {
            _candidates.value = emptyList()
            onCursorCandidates(emptyList())
        }
        if (activeSwipe == null && activeTrailing == null) return false
        val before = editor.getTextBeforeCursor(2).orEmpty()
        if (before.isNotEmpty() && !before.last().isWhitespace()) {
            editor.commitText(" ")
            return true
        }
        return false
    }

    private fun expectedPostCommitCursor(beforeCursor: Int?, delta: Int): Int? {
        val liveCursor = editor.cursorSelection()?.first
        return when {
            liveCursor != null && beforeCursor != null && liveCursor == beforeCursor -> beforeCursor + delta
            else -> liveCursor ?: beforeCursor?.let { it + delta }
        }
    }

    fun swipe(
        centersPx: FloatArray,
        pointsXyt: FloatArray,
        shiftMode: Int,
        fromQuick: Boolean = false,
        onApplied: () -> Unit = {},
    ) {
        if (closed || centersPx.size != 52 || pointsXyt.size < 6 || pointsXyt.size % 3 != 0) return
        if (inspectingWord) reset()
        if (word.isNotEmpty()) finish()
        cancelSuggestionWork()
        contextWindow.onTyping()
        undo = null
        swipeCommit = null
        quick = false
        quickSnapshot = null
        val id = ++request
        val before = editor.getTextBeforeCursor(512).orEmpty()
        val plannedSpace = if (needsSwipeLeadingSpace(before)) " " else ""
        val leftForLm = before + plannedSpace
        val centersCopy = centersPx.copyOf()
        val pointsCopy = pointsXyt.copyOf()
        scope.launch {
            val decoded = withContext(worker) {
                runCatching {
                    if (engine == null) engine = loader()
                    engine?.swipe(leftForLm, centersCopy, pointsCopy, shiftMode).orEmpty()
                }.onFailure(onError).getOrDefault(emptyList())
            }
            if (closed || id != request || word.isNotEmpty()) return@launch
            val top = decoded.firstOrNull()?.word?.takeIf { it.isNotEmpty() } ?: return@launch
            val liveBefore = editor.getTextBeforeCursor(64).orEmpty()
            val actualSpace = if (needsSwipeLeadingSpace(liveBefore)) " " else ""
            val beforeCursor = editor.cursorSelection()?.first
            val committedText = actualSpace + top
            editor.commitText(committedText)
            val postCursor = expectedPostCommitCursor(beforeCursor, committedText.length)
            swipeCommit = SwipeCommit(actualSpace, top, postCursor)
            pendingSwipeSpace = SwipeTrailingSpace(top, postCursor)
            swipeTracker.onSwipeCommitted(
                left = leftForLm,
                committed = top,
                candidates = decoded,
                shiftMode = shiftMode,
                quick = fromQuick,
                centers = centersCopy,
                points = pointsCopy,
            )
            candidateRequest = id
            val rows = decoded.map { it.word }.distinct().take(8)
                .mapIndexed { idx, candidate -> HandwritingCandidate(candidate, idx) }
            _candidates.value = rows
            onCursorCandidates(rows)
            onApplied()
        }
    }

    fun refreshNextWords() {
        if (!sharedSuggestions || word.isNotEmpty() || inspectingWord || closed || activeSwipeCommit() != null) return
        val left=editor.getTextBeforeCursor(512).orEmpty()
        val right=editor.getTextAfterCursor(256).orEmpty()
        if (unifiedEngine != null) {
            quick = false; quickSnapshot = null
            startUnifiedLookup("", left, right)
            return
        }
        cancelSuggestionWork(); val id=++request
        nextWordsJob = scope.launch {
            val words=withContext(worker) {
                runCatching {
                    if(engine==null) engine=loader()
                    engine?.nextWords(left,right).orEmpty()
                }.onFailure(onError).getOrDefault(emptyList())
            }
            if(!closed && id==request && word.isEmpty())
                _candidates.value=words.take(8).mapIndexed { i,text -> HandwritingCandidate(text,i) }
        }
    }

    fun canSelect(text: String) = (!hasUnifiedSuggestions || candidateRequest == request) && _candidates.value.any { it.text == text }

    fun finish(delimiter: String = "", correct: Boolean = false, chineseMatch: Boolean = false,
               selected: String? = null): Boolean {
        cursorWord?.let { target ->
            if (selected == null) { reset(); return false }
            if (!canSelect(selected) || !cursorWordMatches(target)) { reset(); return false }
            val wasQuick = quick
            val replaced = editor.replaceWordAtCursor(target.before, target.after, selected)
            if (replaced) {
                editTracker.onCursorWordReplaced(target.left, target.before + target.after, selected, wasQuick)
                swipeTracker.onCursorWordReplaced(target.left, target.before + target.after, selected)
            }
            reset()
            return replaced
        }
        if (word.isEmpty()) {
            if(selected!=null && canSelect(selected)) {
                activeSwipeCommit()?.let { record ->
                    val expected = record.prefixSpace + record.word
                    val beforeCursor = editor.cursorSelection()?.first
                    val replaced = if (selected == record.word) true else {
                        editor.replaceTextBeforeCursor(expected, record.prefixSpace + selected)
                    }
                    if (replaced) swipeTracker.onSwipeCandidateSelected(selected)
                    val postCursor = if (selected == record.word) record.cursor
                        else expectedPostCommitCursor(beforeCursor, selected.length - record.word.length)
                    reset()
                    if (replaced) pendingSwipeSpace = SwipeTrailingSpace(selected, postCursor)
                    return replaced
                }
                val left=editor.getTextBeforeCursor(1).orEmpty()
                editor.commitText((if(left.lastOrNull()?.isLetterOrDigit()==true) " " else "")+selected)
                reset(preserveDisplay = hasUnifiedSuggestions);return true
            }
            if (swipeCommit != null) reset() else undo = null
            return false
        }
        val allowCorrection = correct && engine?.supportsAutomaticCorrection != false
        val original = word
        val originalLeft=editor.getTextBeforeCursor(512).orEmpty().removeSuffix(original)
        val evidence=FloatArray(taps.size*2) { Float.NaN }.also { values ->
            taps.forEachIndexed { i,t -> t?.let { values[i*2]=it.x;values[i*2+1]=it.y } }
        }
        if(selected!=null) {
            engine?.selected(original.lowercase(Locale.ROOT),selected.lowercase(Locale.ROOT),centers,evidence)
            memory?.recordSelection(original, selected)
        }
        // An apostrophe followed by a boundary is a closing quote, rather than a contraction.
        val quote = if (original.last() in "'’" && apostropheBase?.first == original.dropLast(1)) original.takeLast(1) else ""
        val source = if (quote.isNotEmpty()) apostropheBase!!.second else prediction
        val currentResult = if (quote.isNotEmpty()) true else resultWord == word
        // Case-only changes preserve the literal Quick letters. A matching
        // Chinese code must not veto their casing while the unified backend
        // operates without loading a separate English engine instance.
        val caseOnly = source.correction?.let { it != original && it.equals(original, ignoreCase = true) } == true
        val allowEnglishDecision=!chineseMatch || unifiedEngine?.allowsQuickCodeCorrections==true ||
            engine?.allowsQuickCodeCorrections==true || caseOnly
        val rawProposed = source.correction?.takeUnless { memory?.shouldSuppressAutoCommit(original, it) == true }
        val proposedCorrection = rawProposed?.let { automaticWord(it, original) + quote }
        val replacement = selected ?: if (allowCorrection && !suppress && allowEnglishDecision && eligible() && currentResult)
            proposedCorrection ?: original else original
        val delayed = pending?.takeIf {
            allowCorrection && !suppress && allowEnglishDecision && eligible() && !currentResult &&
                selected == null && delimiter.isNotEmpty()
        }
        // Only replace composition still immediately before this cursor.
        if (!editor.getTextBeforeCursor(original.length).orEmpty().endsWith(original)) {
            reset(); return false
        }
        val replaceCount=if(selected!=null) source.replacementSpans[selected.lowercase(Locale.ROOT)]?.coerceAtLeast(original.length) ?: original.length
            else if(replacement!=original) source.replaceBefore.coerceAtLeast(original.length) else original.length
        var undoOriginal=original
        if(replaceCount>original.length) {
            val before=editor.getTextBeforeCursor(replaceCount).orEmpty()
            val prefix=before.dropLast(original.length)
            // Only one immediately adjacent ASCII fragment plus its space.
            if(before.length!=replaceCount || !prefix.endsWith(' ') || prefix.dropLast(1).isEmpty() ||
                !prefix.dropLast(1).all { it.isAsciiLetter() }) { reset();return false }
            editor.finishComposingText()
            if(!editor.replaceTextBeforeCursor(before,replacement+delimiter)) { editor.commitText(delimiter);reset();return true }
            undoOriginal=before
        } else editor.commitText(replacement + delimiter)
        val record = if (replacement != original && selected == null && allowCorrection)
            Undo(undoOriginal, replacement + delimiter, quick, editor.cursorSelection()?.first) else null
        val wasQuick = quick
        val cursor = editor.cursorSelection()?.first
        val mayReconsider=allowCorrection && !suppress && allowEnglishDecision && eligible() && selected==null && delimiter==" "
        val remember=mayReconsider && currentResult && (!source.known || source.reconsiderKnown) && source.correction==null && replacement==original
        val originalCenters=centers.copyOf()
        val episodeLeft = if (replaceCount > original.length) originalLeft.dropLast(replaceCount - original.length) else originalLeft
        editTracker.onWordCommitted(
            left = episodeLeft,
            typed = undoOriginal,
            committed = replacement,
            selected = selected,
            proposedCorrection = proposedCorrection,
            known = source.known,
            candidates = source.candidates,
            quick = wasQuick,
            centers = originalCenters,
            points = evidence,
        )
        swipeTracker.onWordCommittedAfterSwipe(episodeLeft, replacement)
        reset(cancelLookup = delayed == null, preserveContext = mayReconsider, preserveDisplay = hasUnifiedSuggestions); undo = record
        if(mayReconsider) contextWindow.boundary(original,replacement,delimiter,originalLeft,originalCenters,evidence,remember)
        if (delayed != null) {
            pendingBoundaryCursor = cursor
            val finishedRequest = request
            scope.launch {
                val result = delayed.await() ?: return@launch
                val fixed = result.correction
                    ?.takeUnless { memory?.shouldSuppressAutoCommit(original, it) == true }
                    ?.let { automaticWord(it, original) } ?: return@launch
                if (fixed == original) return@launch
                val selection = editor.cursorSelection()
                if (closed || request != finishedRequest || word.isNotEmpty() ||
                    (selection != null && (selection.first != selection.second ||
                        (cursor != null && selection.first != cursor)))) return@launch
                pendingBoundaryCursor = null
                if (editor.replaceTextBeforeCursor(original + delimiter, fixed + delimiter)) {
                    editTracker.onDelayedBoundaryCorrection(original, fixed)
                    undo = Undo(original, fixed + delimiter, wasQuick, editor.cursorSelection()?.first)
                }
            }
        }
        return true
    }

    fun delete(): Boolean {
        if (inspectingWord) reset()
        if(contextWindow.undo()) return true
        contextWindow.clear()
        undo?.let { record ->
            undo = null
            val selection = editor.cursorSelection()
            if ((selection == null || (selection.first == selection.second &&
                    (record.cursor == null || record.cursor == selection.first))) &&
                editor.replaceTextBeforeCursor(record.committed, "")) {
                val committedWord = record.committed.trimEnd { !it.isAsciiLetter() && it !in "'’" }
                engine?.rejected(record.original.lowercase(Locale.ROOT),committedWord.lowercase(Locale.ROOT))
                memory?.recordRejection(record.original, committedWord)
                editTracker.onUndo(record.original, committedWord)
                quick = record.quick; safeStart = true; word = record.original; suppress = true
                taps.clear(); repeat(word.length) { taps += null }
                if (!quick) editor.setComposingText(word)
                refresh()
                return true
            }
        }
        activeSwipeCommit()?.let { record ->
            val expected = record.prefixSpace + record.word
            val deleted = editor.replaceTextBeforeCursor(expected, "")
            reset()
            if (deleted) {
                swipeTracker.onSwipeDeleted()
                return true
            }
        }
        if (!quick && word.isNotEmpty()) {
            val nextWord = word.dropLast(1)
            editor.setComposingText(nextWord)
            update(nextWord, null)
            if (nextWord.isEmpty()) editor.finishComposingText()
            return true
        }
        return false
    }

    fun reset(cancelLookup: Boolean = true, preserveContext: Boolean = false, preserveDisplay: Boolean = false) {
        if(!preserveContext) contextWindow.clear()
        if (cancelLookup) cancelSuggestionWork()
        if (inspectingWord || swipeCommit != null) onCursorCandidates(emptyList())
        cursorWord = null
        _cursorWordActive.value = false
        pending = null; ++request; word = ""; taps.clear(); centers = FloatArray(0)
        pendingBoundaryCursor = null
        resultWord = null; prediction = EnglishPrediction()
        if (!preserveDisplay) _candidates.value = emptyList()
        apostropheBase = null
        suppress = false; undo = null; swipeCommit = null; pendingSwipeSpace = null; safeStart = true
    }

    fun onSelectionChanged(newStart: Int, newEnd: Int, composingEnd: Int) {
        if(word.isEmpty()) contextWindow.selectionChanged(newStart,newEnd)
        pendingBoundaryCursor?.let { expected ->
            if (newStart != expected || newEnd != expected) {
                ++request; pendingBoundaryCursor = null
            }
        }
        if (newStart != newEnd || (word.isNotEmpty() && newStart != composingEnd)) {
            // The platform owns the composition now; don't write through a moved cursor.
            editor.finishComposingText(); reset()
        } else if (word.isEmpty()) {
            if (undo != null) {
                // Own commit callbacks preserve undo only while its exact suffix remains at the cursor.
                val selection = editor.cursorSelection()
                if ((selection != null && (selection.first != selection.second ||
                        (undo!!.cursor != null && undo!!.cursor != selection.first))) ||
                    !editor.getTextBeforeCursor(undo!!.committed.length).orEmpty().endsWith(undo!!.committed)) undo = null
            }
            if (swipeCommit != null && activeSwipeCommit() == null) {
                _candidates.value = emptyList()
                onCursorCandidates(emptyList())
            }
            if (pendingSwipeSpace != null) activeSwipeTrailingSpace()
        }
    }

    /** Inspect committed text without acquiring composition or applying automatic correction. */
    fun inspectWordAtCursor(): Boolean {
        if (closed || word.isNotEmpty() || activeSwipeCommit() != null) return false
        val selection = editor.cursorSelection()
        val before = editor.getTextBeforeCursor(512).orEmpty()
        val after = editor.getTextAfterCursor(256).orEmpty()
        val chars: (Char) -> Boolean = { it.isAsciiLetter() || it in "'’" }
        val head = before.takeLastWhile(chars)
        val tail = after.takeWhile(chars)
        val text = head + tail
        val left = before.dropLast(head.length)
        val right = after.drop(tail.length)
        if (selection == null || selection.first != selection.second || text.length !in 1..64 ||
            text.firstOrNull()?.isAsciiLetter() != true || text.lastOrNull()?.isAsciiLetter() != true ||
            !safeWordStart(left) || right.firstOrNull()?.let(::tokenCharacter) == true) {
            if (inspectingWord) reset()
            return false
        }
        val target = CursorWord(head, tail, selection.first, left, right)
        if (cursorWord == target) return true
        reset()
        quick = false; quickSnapshot = null
        cursorWord = target
        _cursorWordActive.value = true
        val id = request
        _candidates.value = listOf(HandwritingCandidate(text, 0))
        onCursorCandidates(_candidates.value)
        val token = unifiedEngine?.newRequest()
        nativeRequest = token
        val lookup = scope.async(worker) {
            try {
                if (token != null) {
                    token.ensureActive()
                    unifiedEngine.compose(token, 0, text, left, right, true).english.also { token.ensureActive() }
                } else {
                    if (engine == null) engine = loader()
                    engine?.predictObserved(text, FloatArray(0), FloatArray(text.length * 2) { Float.NaN }, left, right)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { onError(error); null }
            finally { token?.close() }
        }
        pending = lookup
        lookup.invokeOnCompletion { token?.close() }
        scope.launch {
            val result = lookup.await()
            if (closed || request != id || cursorWord != target || !cursorWordMatches(target)) return@launch
            candidateRequest = id
            _candidates.value = (listOf(text) + result?.candidates.orEmpty().map { caseWord(it.word, text) })
                .distinct().take(9).mapIndexed { i, candidate -> HandwritingCandidate(candidate, i) }
            onCursorCandidates(_candidates.value)
        }
        return true
    }

    private fun cursorWordMatches(target: CursorWord) =
        editor.cursorSelection() == (target.cursor to target.cursor) &&
            editor.getTextBeforeCursor(512).orEmpty() == target.left + target.before &&
            editor.getTextAfterCursor(256).orEmpty() == target.after + target.right

    fun flushAutocorrectEpisodes() {
        editTracker.onSessionFinished()
        swipeTracker.onSessionFinished()
    }

    override fun close() {
        closed=true;editTracker.onSessionFinished();swipeTracker.onSessionFinished();reset()
        // Closing an ONNX session must serialize with in-flight inference.
        scope.launch(worker) { (engine as? AutoCloseable)?.close() }.invokeOnCompletion { scope.cancel() }
    }
}

internal fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'

internal fun needsSwipeLeadingSpace(before: String): Boolean {
    val last = before.lastOrNull() ?: return false
    if (last.isWhitespace()) return false
    return last.isAsciiLetter() || last.isDigit() || last in ".,!?;:)]}"
}

internal fun extractWordBeforeCursor(textBeforeCursor: String?): String {
    if (textBeforeCursor.isNullOrEmpty()) return ""
    var i = textBeforeCursor.length - 1
    if (i < 0 || !textBeforeCursor[i].isAsciiLetter()) return ""
    while (i >= 0) {
        val c = textBeforeCursor[i]
        if (c.isAsciiLetter()) {
            i--
        } else if ((c == '\'' || c == '’') && i > 0 && textBeforeCursor[i - 1].isAsciiLetter()) {
            i--
        } else {
            break
        }
    }
    return textBeforeCursor.substring(i + 1)
}

private val REPAIR_UNLEARN_SIGNALS = setOf(
    "backspace_retype_repair",
    "backspace_then_select",
    "cursor_inspect_repair",
)

internal fun tokenCharacter(c: Char) = c.isAsciiLetter() || c.isDigit() || c in "_@/-"
internal fun safeWordStart(before: String): Boolean {
    if (before.lastOrNull()?.let(::tokenCharacter) == true) return false
    if (before.lastOrNull()?.let { it in "'’" } == true && before.dropLast(1).lastOrNull()?.isAsciiLetter() == true) return false
    val token = before.takeLastWhile { !it.isWhitespace() && it.code < 128 }.lowercase(Locale.ROOT)
    return '@' !in token && "://" !in token && !token.startsWith("www.")
}
internal fun caseWord(word: String, typed: String): String = when {
    typed == typed.uppercase(Locale.ROOT) -> word.uppercase(Locale.ROOT)
    typed.firstOrNull()?.isUpperCase() == true -> word.replaceFirstChar { it.uppercaseChar() }
    else -> word
}
internal fun englishAllowed(inputType: Int?): Boolean {
    inputType ?: return true
    val cls = inputType and InputType.TYPE_MASK_CLASS
    if (cls != InputType.TYPE_CLASS_TEXT && cls != InputType.TYPE_NULL) return false
    if (inputType and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0) return false
    return inputType and InputType.TYPE_MASK_VARIATION !in setOf(
        InputType.TYPE_TEXT_VARIATION_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_URI,
        InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
        InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
        InputType.TYPE_TEXT_VARIATION_PERSON_NAME,
        InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS,
        InputType.TYPE_TEXT_VARIATION_FILTER,
        InputType.TYPE_TEXT_VARIATION_PHONETIC,
    )
}
