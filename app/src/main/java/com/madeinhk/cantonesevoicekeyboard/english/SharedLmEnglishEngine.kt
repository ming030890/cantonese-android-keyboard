package com.madeinhk.cantonesevoicekeyboard.english

import org.json.JSONArray
import org.json.JSONObject

/** Spelling candidates and completion ranked by the one shared keyboard LM. */
internal class SharedLmEnglishEngine(
    private val contextHandle: () -> Long,
    private val complete: (Long, String, String) -> List<String> = { handle, left, prefix ->
        nativeComplete(handle, left, prefix).orEmpty().toList()
    },
    private val rank: (Long, String, String, List<String>, String) -> List<String> = { handle, left, right, words, observed ->
        val array = JSONArray(checkNotNull(nativeRank(handle, left, right, words.toTypedArray(), observed)))
        val order = (0 until array.length()).map(array::getInt)
        check(order.sorted() == words.indices.toList())
        order.map(words::get)
    },
    private val suggest: ((Long, String, String) -> EnglishPrediction)? = null,
    private val swipeDecode: (Long, String, FloatArray, FloatArray, Int) -> List<EnglishCandidate> = { handle, left, centers, points, shiftMode ->
        val rows = JSONArray(checkNotNull(nativeSwipe(handle, left, centers, points, shiftMode)))
        (0 until rows.length()).map { i ->
            val row = rows.getJSONObject(i)
            EnglishCandidate(
                word = row.getString("word"),
                score = row.getDouble("score"),
                editCost = 0.0,
                edits = 0,
                completedChars = 0,
            )
        }
    },
    private val memory: UserAutocorrectMemory? = null,
) : EnglishCandidateEngine {
    override val supportsAutomaticCorrection = true
    override val supportsContextRevision = true
    // Native acceptance already decides whether the English repair is confident.
    override val allowsQuickCodeCorrections = true
    override fun nextWords(left: String, right: String) = complete(contextHandle(), left, "").distinct()
    override fun predict(word: String, centers: FloatArray, points: FloatArray, left: String, right: String): EnglishPrediction =
        predictObserved(word, centers, points, left, right)

    override fun predictObserved(word: String, centers: FloatArray, points: FloatArray, left: String, right: String): EnglishPrediction {
        if (word.isEmpty()) return EnglishPrediction(reason = "shared_lm_completion")
        val handle = contextHandle()
        val result = suggest?.invoke(handle, left, word) ?: run {
            val json = JSONObject(checkNotNull(nativeSuggest(handle, left, word, centers, points)))
            val rows = json.getJSONArray("candidates")
            val parsed = (0 until rows.length()).map { i ->
                val row = rows.getJSONObject(i)
                val edits = row.getInt("edits")
                EnglishCandidate(
                    row.getString("word"),
                    row.getDouble("score"),
                    2.0 * edits,
                    edits,
                    row.getInt("completedChars"),
                )
            }
            EnglishPrediction(
                candidates = parsed,
                correction = if (json.isNull("correction")) null else json.getString("correction"),
                known = json.getBoolean("known"),
                reconsiderKnown = parsed.isNotEmpty(),
                replaceBefore = word.length,
                reason = "shared_lm_spelling",
            )
        }
        val candidates=result.candidates.filter { it.word != word }
            .distinctBy { it.word.lowercase(java.util.Locale.ROOT) }
        val rawCorrection = result.correction?.takeIf { fix -> candidates.any { it.word==fix } }
        val effectiveCorrection = if (memory?.shouldSuppressAutoCommit(word, rawCorrection) == true) null else rawCorrection
        return result.copy(candidates=candidates,
            correction=effectiveCorrection,
            plausiblePrefix=candidates.any {it.completedChars>0})
    }

    override fun reconsiderObserved(word: String, centers: FloatArray, points: FloatArray, left: String, right: String): EnglishPrediction {
        if (word.isEmpty() || right.isBlank() || suggest != null) return EnglishPrediction(reason = "shared_lm_context_revision")
        val handle = contextHandle()
        val json = JSONObject(checkNotNull(nativeReconsider(handle, left, word, right, centers, points)))
        val rawCorrection = if (json.isNull("correction")) null else json.getString("correction")
        val effectiveCorrection = if (memory?.shouldSuppressAutoCommit(word, rawCorrection) == true) null else rawCorrection
        return EnglishPrediction(
            correction = effectiveCorrection,
            known = json.getBoolean("known"),
            confidence = if (effectiveCorrection != null) 1.0 else null,
            requiredConfidence = 0.5,
            replaceBefore = word.length,
            reason = "shared_lm_context_revision",
        )
    }

    override fun selected(word: String, replacement: String, centers: FloatArray, points: FloatArray) {
        memory?.recordSelection(word, replacement)
    }

    override fun rejected(word: String, replacement: String) {
        memory?.recordRejection(word, replacement)
    }

    override fun rankCandidates(left: String, right: String, candidates: List<String>, observed: String): List<String> =
        rank(contextHandle(), left, right, candidates, observed)

    override fun swipe(left: String, centers: FloatArray, points: FloatArray, shiftMode: Int): List<EnglishCandidate> =
        swipeDecode(contextHandle(), left, centers, points, shiftMode)

    companion object {
        @JvmStatic private external fun nativeSuggest(handle: Long, left: String, typed: String, centers: FloatArray, points: FloatArray): String?
        @JvmStatic private external fun nativeReconsider(handle: Long, left: String, typed: String, right: String, centers: FloatArray, points: FloatArray): String?
        @JvmStatic private external fun nativeComplete(handle: Long, left: String, prefix: String): Array<String>?
        @JvmStatic private external fun nativeRank(handle: Long, left: String, right: String, words: Array<String>, observed: String): String?
        @JvmStatic private external fun nativeSwipe(handle: Long, left: String, centers: FloatArray, points: FloatArray, shiftMode: Int): String?
    }
}
