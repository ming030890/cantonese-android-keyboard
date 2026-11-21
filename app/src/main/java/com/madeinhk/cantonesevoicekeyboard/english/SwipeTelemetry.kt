package com.madeinhk.cantonesevoicekeyboard.english

import android.content.Context
import com.madeinhk.cantonesevoicekeyboard.BuildConfig
import com.madeinhk.cantonesevoicekeyboard.ModelAssetPack
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.round

internal data class SwipeEpisode(
    val timestampMillis: Long,
    val layout: String,
    val shiftMode: Int,
    val left: String,
    val autoCommitted: String,
    val target: String,
    val signal: String,
    val candidates: List<EnglishCandidate> = emptyList(),
    val centers: FloatArray = FloatArray(0),
    val points: FloatArray = FloatArray(0),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("schema", 1)
        put("kind", "swipe")
        put("ts", timestampMillis)
        put("layout", layout)
        put("shift_mode", shiftMode)
        put("left", left)
        put("auto_committed", autoCommitted)
        put("target", target)
        put("signal", signal)
        if (candidates.isNotEmpty()) {
            put("candidates", JSONArray().also { arr ->
                candidates.take(8).forEach { cand ->
                    arr.put(JSONObject().apply {
                        put("word", cand.word)
                        if (cand.score.isFinite()) put("score", round1(cand.score))
                    })
                }
            })
        }
        if (centers.isNotEmpty()) {
            put("centers", JSONArray().also { arr ->
                centers.forEach { v -> arr.put(if (v.isFinite()) round1(v.toDouble()) else JSONObject.NULL) }
            })
        }
        if (points.isNotEmpty()) {
            put("points", JSONArray().also { arr ->
                points.forEach { v -> arr.put(if (v.isFinite()) round1(v.toDouble()) else JSONObject.NULL) }
            })
        }
    }

    private companion object {
        fun round1(value: Double): Double = round(value * 10.0) / 10.0
    }
}

/**
 * Observes post-swipe user behavior (candidate strip selection, immediate delete + retype/reswipe,
 * cursor-inspect repair, and unchallenged accept) to produce self-labeled gesture-to-word pairs.
 */
internal class SwipeEditTracker(
    private val now: () -> Long = System::currentTimeMillis,
    private val onEpisode: (SwipeEpisode) -> Unit,
) {
    private data class PendingSwipe(
        val timestampMillis: Long,
        val layout: String,
        val shiftMode: Int,
        val left: String,
        val committed: String,
        val candidates: List<EnglishCandidate>,
        val centers: FloatArray,
        val points: FloatArray,
        var deleted: Boolean = false,
    )

    private var pending: PendingSwipe? = null

    fun onSwipeCommitted(
        left: String,
        committed: String,
        candidates: List<EnglishCandidate>,
        shiftMode: Int,
        quick: Boolean,
        centers: FloatArray,
        points: FloatArray,
    ) {
        val nowMs = now()
        val trimmedLeft = normalizeLeft(left)
        val layout = if (quick) "quick" else "english"
        val prev = pending
        if (prev != null) {
            val withinWindow = nowMs - prev.timestampMillis in 0..EDIT_WINDOW_MS
            if (prev.deleted && withinWindow && sameLeftContext(trimmedLeft, prev.left) && committed != prev.committed) {
                emit(prev, target = committed, signal = "swipe_backspace_reswipe", timestampMillis = nowMs)
                pending = null
            } else {
                flushPending(nowMs)
            }
        }
        pending = PendingSwipe(
            timestampMillis = nowMs,
            layout = layout,
            shiftMode = shiftMode,
            left = trimmedLeft,
            committed = committed,
            candidates = candidates.take(8),
            centers = centers.copyOf(),
            points = points.copyOf(),
        )
    }

    fun onSwipeCandidateSelected(selected: String) {
        val current = pending ?: return
        if (current.deleted) return
        val nowMs = now()
        val signal = if (selected == current.committed) "swipe_accepted" else "swipe_candidate_selected"
        emit(current, target = selected, signal = signal, timestampMillis = nowMs)
        pending = null
    }

    fun onSwipeDeleted() {
        val current = pending ?: return
        current.deleted = true
    }

    fun onWordCommittedAfterSwipe(left: String, committed: String) {
        val current = pending ?: return
        val nowMs = now()
        val trimmedLeft = normalizeLeft(left)
        val withinWindow = nowMs - current.timestampMillis in 0..EDIT_WINDOW_MS
        if (current.deleted && withinWindow && sameLeftContext(trimmedLeft, current.left) && committed.isNotEmpty()) {
            emit(current, target = committed, signal = "swipe_backspace_retype", timestampMillis = nowMs)
            pending = null
            return
        }
        flushPending(nowMs)
    }

    fun onCursorWordReplaced(left: String, original: String, replacement: String) {
        val current = pending ?: return
        val nowMs = now()
        val trimmedLeft = normalizeLeft(left)
        if (!current.deleted && sameLeftContext(trimmedLeft, current.left) && current.committed == original && replacement != original) {
            emit(current, target = replacement, signal = "swipe_cursor_inspect_repair", timestampMillis = nowMs)
            pending = null
            return
        }
        flushPending(nowMs)
    }

    fun onSessionFinished() {
        flushPending(now())
    }

    private fun flushPending(nowMs: Long) {
        val current = pending ?: return
        pending = null
        if (current.deleted) {
            emit(current, target = "", signal = "swipe_deleted", timestampMillis = nowMs)
        } else {
            emit(current, target = current.committed, signal = "swipe_accepted", timestampMillis = nowMs)
        }
    }

    private fun emit(swipe: PendingSwipe, target: String, signal: String, timestampMillis: Long) {
        onEpisode(
            SwipeEpisode(
                timestampMillis = timestampMillis,
                layout = swipe.layout,
                shiftMode = swipe.shiftMode,
                left = swipe.left,
                autoCommitted = swipe.committed,
                target = target,
                signal = signal,
                candidates = swipe.candidates,
                centers = swipe.centers,
                points = swipe.points,
            )
        )
    }

    companion object {
        private const val EDIT_WINDOW_MS = 30_000L
        private const val MAX_LEFT_CHARS = 128

        private fun normalizeLeft(left: String): String =
            if (left.length <= MAX_LEFT_CHARS) left else left.takeLast(MAX_LEFT_CHARS)

        private fun sameLeftContext(a: String, b: String): Boolean =
            a.trimEnd() == b.trimEnd()
    }
}

/**
 * Local JSONL queue and background Wi-Fi LAN uploader for swipe gesture-word pairs
 * on Internal Testing Track builds only. Public Play release builds never write or send data.
 */
internal object SwipeTelemetryStore {
    private const val DIR_NAME = "swipe_telemetry"
    private const val FILE_NAME = "pending.jsonl"
    private const val MAX_PENDING_LINES = 1000
    private const val SYNC_COOLDOWN_MS = 15_000L

    internal val DEFAULT_ENDPOINTS = listOf(
        "http://192.168.1.243:8765/api/v1/swipe-episodes",
        "http://Tonys-Mac-mini-2.local:8765/api/v1/swipe-episodes",
    )

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "SwipeTelemetry").apply { isDaemon = true }
    }
    private val lastSyncAttemptMs = AtomicLong(0L)
    private val purgedForPublicRelease = AtomicBoolean(false)

    private fun purgeLegacyDataIfDisabled(context: Context?) {
        if (context == null || !purgedForPublicRelease.compareAndSet(false, true)) return
        val appContext = context.applicationContext ?: context
        executor.execute {
            runCatching {
                File(appContext.filesDir, DIR_NAME).takeIf { it.exists() }?.deleteRecursively()
            }
        }
    }

    fun record(context: Context?, episode: SwipeEpisode) {
        if (!BuildConfig.INTERNAL_TRACK) {
            purgeLegacyDataIfDisabled(context)
            return
        }
        if (context == null) return
        val appContext = context.applicationContext ?: context
        val line = episode.toJson().toString()
        executor.execute {
            runCatching {
                val file = pendingFile(appContext)
                AutocorrectTelemetryStore.appendLineBounded(file, line, MAX_PENDING_LINES)
                maybeSyncOnExecutor(appContext, file)
            }
        }
    }

    fun flushIfOnWifi(context: Context?) {
        if (!BuildConfig.INTERNAL_TRACK) {
            purgeLegacyDataIfDisabled(context)
            return
        }
        if (context == null) return
        val appContext = context.applicationContext ?: context
        executor.execute {
            runCatching {
                val file = pendingFile(appContext)
                maybeSyncOnExecutor(appContext, file, forceAttempt = true)
            }
        }
    }

    private fun pendingFile(context: Context): File =
        File(File(context.filesDir, DIR_NAME).apply { mkdirs() }, FILE_NAME)

    private fun maybeSyncOnExecutor(context: Context, file: File, forceAttempt: Boolean = false) {
        if (!file.exists() || file.length() == 0L) return
        val now = System.currentTimeMillis()
        val last = lastSyncAttemptMs.get()
        if (!forceAttempt && now - last < SYNC_COOLDOWN_MS) return
        if (!ModelAssetPack.hasUnmeteredNetwork(context)) return
        lastSyncAttemptMs.set(now)
        AutocorrectTelemetryStore.syncFileToEndpoints(file, DEFAULT_ENDPOINTS)
    }
}
