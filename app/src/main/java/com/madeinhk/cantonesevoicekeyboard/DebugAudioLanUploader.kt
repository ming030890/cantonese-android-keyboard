package com.madeinhk.cantonesevoicekeyboard

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Internal-build-only LAN uploader that sends recorded voice WAV + transcript
 * to the developer's Mac mini receiver when on the same Wi-Fi/Ethernet network.
 * Compiled out / unreachable in production release builds (`BuildConfig.INTERNAL_TRACK == false`).
 */
object DebugAudioLanUploader {
    private const val TAG = "DebugAudioLanUploader"
    private const val CONNECT_TIMEOUT_MS = 1500
    private const val READ_TIMEOUT_MS = 5000
    private const val MAX_FLUSH_PER_TRIGGER = 10

    suspend fun uploadAndFlush(context: Context) = withContext(Dispatchers.IO) {
        if (!BuildConfig.INTERNAL_TRACK) return@withContext
        if (!DebugAudioSettings.isCollectAudioToLanEnabled(context)) return@withContext
        if (!isOnLocalNetwork(context)) return@withContext

        val baseUrl = DebugAudioSettings.getLanCollectorUrl(context).trimEnd('/')
        val keepLocalCopy = DebugAudioSettings.isStoreDebugAudioEnabled(context)
        val pending = DebugAudioStore.list(context)
            .filter { !it.isSynced && it.inferenceCompleted && it.inputAudioFile.isFile }
            .take(MAX_FLUSH_PER_TRIGGER)

        for (rec in pending) {
            val ok = uploadRecording(baseUrl, rec)
            if (ok) {
                if (keepLocalCopy) {
                    DebugAudioStore.markSynced(context, rec.id, true)
                } else {
                    if (!DebugAudioStore.deleteRecording(context, rec.id)) {
                        DebugAudioStore.markSynced(context, rec.id, true)
                    }
                }
            } else {
                // Server unreachable on this Wi-Fi; stop early and retry next utterance.
                break
            }
        }
    }

    suspend fun checkHealth(baseUrl: String): String = withContext(Dispatchers.IO) {
        if (!BuildConfig.INTERNAL_TRACK) return@withContext "Disabled"
        val cleaned = baseUrl.trim().trimEnd('/')
        runCatching {
            val conn = (URL("$cleaned/health").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }
            try {
                val code = conn.responseCode
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                if (code == 200) {
                    val count = runCatching { JSONObject(body).optInt("count", 0) }.getOrDefault(0)
                    "Connected ($count clips stored)"
                } else {
                    "HTTP $code"
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse { err ->
            "Unreachable (${err.javaClass.simpleName})"
        }
    }

    private fun isOnLocalNetwork(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun uploadRecording(baseUrl: String, rec: DebugRecording): Boolean {
        val wavFile: File = rec.inputAudioFile
        if (!wavFile.isFile || wavFile.length() <= 44L) return false
        return runCatching {
            val conn = (URL("$baseUrl/upload").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setFixedLengthStreamingMode(wavFile.length())
                setRequestProperty("Content-Type", "audio/wav")
                setRequestProperty("X-Recording-Id", urlEncode(rec.id))
                setRequestProperty("X-Transcript", urlEncode(rec.modelTranscript))
                setRequestProperty("X-Duration-Ms", rec.durationMillis.toString())
                setRequestProperty("X-Version-Code", BuildConfig.VERSION_CODE.toString())
                setRequestProperty("X-Version-Name", urlEncode(BuildConfig.VERSION_NAME))
                setRequestProperty("X-Device-Model", urlEncode("${Build.MANUFACTURER} ${Build.MODEL}".trim()))
                setRequestProperty("X-Timestamp-Ms", rec.createdAtMillis.toString())
            }
            try {
                conn.outputStream.use { out ->
                    wavFile.inputStream().use { input -> input.copyTo(out) }
                }
                val code = conn.responseCode
                if (code in 200..299) {
                    true
                } else {
                    Log.w(TAG, "LAN upload failed for ${rec.id}: HTTP $code")
                    false
                }
            } finally {
                conn.disconnect()
            }
        }.onFailure { err ->
            Log.d(TAG, "LAN upload skipped/failed for ${rec.id}: ${err.message}")
        }.getOrDefault(false)
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
