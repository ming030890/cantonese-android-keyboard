package com.qwenasr

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Full on-device ARM64 E2E streaming test exercising the exact JNI path used by
 * VoiceInputCoordinator: QAsrEngine.loadModel -> startVadSession -> 64 ms (2048 B)
 * PCM16 direct ByteBuffer pushPcm16Chunk -> stopVadSession(finalize = true).
 */
@RunWith(AndroidJUnit4::class)
class TinyAsrStreamingE2ETest {

    companion object {
        private const val TAG = "TinyAsrStreamingE2E"
        private const val TEST_DIR = "/data/local/tmp/tinyasr_test"
    }

    @Test
    fun testStreamingVadSessionAndFileParityOnEmulator() {
        val modelDir = File(TEST_DIR)
        assertTrue("Missing $TEST_DIR/model.tzf", File(modelDir, "model.tzf").isFile)
        assertTrue("Missing $TEST_DIR/silero_vad.onnx", File(modelDir, "silero_vad.onnx").isFile)

        val engine = QAsrEngine()
        val tLoad0 = SystemClock.elapsedRealtime()
        assertTrue("QAsrEngine.loadModel failed", engine.loadModel(modelDir.absolutePath, 4))
        val loadMs = SystemClock.elapsedRealtime() - tLoad0
        Log.i(TAG, "Loaded TinyASR model on Android ARM64 in ${loadMs} ms")

        try {
            assertTrue("setLanguage(Cantonese) failed", engine.setLanguage("Cantonese"))

            val clips = listOf(
                "clip1.wav" to "而家新版",
                "clip2.wav" to "停",
                "clip145.wav" to "BB",
            )

            for ((wavName, expectedSubstring) in clips) {
                val wavFile = File(modelDir, wavName)
                assertTrue("Missing test WAV: ${wavFile.absolutePath}", wavFile.isFile)
                val pcm16Bytes = readWavPcm16Bytes(wavFile)
                val durSec = pcm16Bytes.size / 2.0 / 16000.0

                val hypotheses = CopyOnWriteArrayList<Pair<Long, String>>()
                val deltas = CopyOnWriteArrayList<String>()
                val completeLatch = CountDownLatch(1)
                var hadError = false

                val tStart = SystemClock.elapsedRealtime()
                val listener = object : QAsrEngine.VadListener {
                    override fun onTranscriptDelta(textDelta: String) {
                        deltas.add(textDelta)
                        Log.i(TAG, "[$wavName] DELTA: $textDelta")
                    }

                    override fun onHypothesisChanged(text: String) {
                        val elapsed = SystemClock.elapsedRealtime() - tStart
                        hypotheses.add(elapsed to text)
                        Log.i(TAG, "[$wavName] HYP @ ${elapsed}ms: $text")
                    }

                    override fun onTranscriptComplete() {
                        Log.i(TAG, "[$wavName] COMPLETE @ ${SystemClock.elapsedRealtime() - tStart}ms")
                        completeLatch.countDown()
                    }

                    override fun onTranscriptError() {
                        hadError = true
                        completeLatch.countDown()
                    }
                }

                assertTrue("startVadSession failed for $wavName", engine.startVadSession(listener, null))

                // Feed 2048-byte (64 ms @ 16kHz mono PCM16) direct ByteBuffer chunks,
                // pacing lightly so the native worker streams live just like real mic capture.
                val directBuffer = ByteBuffer.allocateDirect(2048).order(ByteOrder.nativeOrder())
                var offset = 0
                while (offset < pcm16Bytes.size) {
                    val len = minOf(2048, pcm16Bytes.size - offset)
                    directBuffer.clear()
                    directBuffer.put(pcm16Bytes, offset, len)
                    directBuffer.position(0)
                    val rc = engine.pushPcm16Chunk(directBuffer, len)
                    assertTrue("pushPcm16Chunk rejected chunk (rc=$rc)", rc >= 0)
                    offset += len
                    Thread.sleep(10)
                }

                val preStopUpdates = hypotheses.size
                val tStop = SystemClock.elapsedRealtime()
                engine.stopVadSession(finalize = true)
                val stopMs = SystemClock.elapsedRealtime() - tStop

                assertTrue("Timed out waiting for onTranscriptComplete", completeLatch.await(10, TimeUnit.SECONDS))
                assertFalse("onTranscriptError fired for $wavName", hadError)

                val finalText = hypotheses.lastOrNull()?.second.orEmpty()
                val deltaText = deltas.joinToString("")
                Log.i(
                    TAG,
                    "[$wavName] dur=${"%.2f".format(durSec)}s | updates=$preStopUpdates->${hypotheses.size} | stop=${stopMs}ms | FINAL=$finalText | DELTA=$deltaText",
                )

                assertTrue("Final transcript was empty for $wavName", finalText.isNotBlank())
                assertTrue(
                    "Expected live streaming updates before stop for $wavName (got $preStopUpdates)",
                    preStopUpdates >= 1,
                )
                assertTrue(
                    "Expected '$expectedSubstring' in '$finalText'",
                    finalText.contains(expectedSubstring),
                )
                assertFalse("Double punctuation bug in '$finalText'", finalText.contains("。."))
                assertFalse("Double punctuation bug in '$finalText'", finalText.contains("！."))
                assertFalse("Double punctuation bug in '$finalText'", finalText.contains("？."))
                assertFalse("Trailing ASCII dot after CJK in '$finalText'", finalText.endsWith(".") && !finalText.endsWith("..."))
                assertTrue("onTranscriptDelta did not record transcript", deltaText == finalText)
            }
        } finally {
            engine.free()
        }
    }

    @Test
    fun testLongestEvalClipStreamingOnEmulator() {
        val modelDir = File(TEST_DIR)
        val wavFile = File(modelDir, "longest_eval.wav")
        assertTrue("Missing $TEST_DIR/model.tzf", File(modelDir, "model.tzf").isFile)
        assertTrue("Missing $TEST_DIR/silero_vad.onnx", File(modelDir, "silero_vad.onnx").isFile)
        assertTrue("Missing ${wavFile.absolutePath}", wavFile.isFile)

        val engine = QAsrEngine()
        val tLoad0 = SystemClock.elapsedRealtime()
        assertTrue("QAsrEngine.loadModel failed", engine.loadModel(modelDir.absolutePath, 1))
        val loadMs = SystemClock.elapsedRealtime() - tLoad0
        Log.i(TAG, "[longest_eval] Loaded TinyASR in ${loadMs} ms")

        try {
            assertTrue("setLanguage(Cantonese) failed", engine.setLanguage("Cantonese"))
            val appCtx = InstrumentationRegistry.getInstrumentation().targetContext
            val lmBytes = appCtx.assets.open("language_model/model.cng").use { it.readBytes() }
            val lmAttached = engine.setLanguageModelBytes(lmBytes)
            Log.i(TAG, "[longest_eval] Attached shared KBLM (${lmBytes.size} B): $lmAttached")
            assertTrue("Failed to attach KBLM", lmAttached)

            val pcm16Bytes = readWavPcm16Bytes(wavFile)
            val durSec = pcm16Bytes.size / 2.0 / 16000.0
            val hypotheses = CopyOnWriteArrayList<Pair<Long, String>>()
            val deltas = CopyOnWriteArrayList<String>()
            val completeLatch = CountDownLatch(1)
            var hadError = false

            val tStart = SystemClock.elapsedRealtime()
            val listener = object : QAsrEngine.VadListener {
                override fun onTranscriptDelta(textDelta: String) {
                    deltas.add(textDelta)
                }

                override fun onHypothesisChanged(text: String) {
                    val elapsed = SystemClock.elapsedRealtime() - tStart
                    hypotheses.add(elapsed to text)
                    Log.i(TAG, "[longest_eval] HYP @ ${elapsed}ms (${text.length} chars): $text")
                }

                override fun onTranscriptComplete() {
                    Log.i(TAG, "[longest_eval] COMPLETE @ ${SystemClock.elapsedRealtime() - tStart}ms")
                    completeLatch.countDown()
                }

                override fun onTranscriptError() {
                    hadError = true
                    completeLatch.countDown()
                }
            }

            assertTrue("startVadSession failed", engine.startVadSession(listener, null))

            val directBuffer = ByteBuffer.allocateDirect(2048).order(ByteOrder.nativeOrder())
            var offset = 0
            while (offset < pcm16Bytes.size) {
                val len = minOf(2048, pcm16Bytes.size - offset)
                directBuffer.clear()
                directBuffer.put(pcm16Bytes, offset, len)
                directBuffer.position(0)
                val rc = engine.pushPcm16Chunk(directBuffer, len)
                assertTrue("pushPcm16Chunk rejected chunk (rc=$rc)", rc >= 0)
                offset += len
                Thread.sleep(20)
            }

            val preStopUpdates = hypotheses.size
            val tStop = SystemClock.elapsedRealtime()
            engine.stopVadSession(finalize = true)
            val stopMs = SystemClock.elapsedRealtime() - tStop

            assertTrue("Timed out waiting for onTranscriptComplete", completeLatch.await(30, TimeUnit.SECONDS))
            assertFalse("onTranscriptError fired", hadError)

            val finalText = hypotheses.lastOrNull()?.second.orEmpty()
            val deltaText = deltas.joinToString("")
            val totalMs = SystemClock.elapsedRealtime() - tStart
            Log.i(
                TAG,
                "[longest_eval] dur=${"%.2f".format(durSec)}s | total=${totalMs}ms | updates=$preStopUpdates->${hypotheses.size} | stop=${stopMs}ms | FINAL=$finalText",
            )

            assertTrue("Final transcript was empty", finalText.isNotBlank())
            assertTrue("Expected live streaming updates before stop (got $preStopUpdates)", preStopUpdates >= 3)
            assertFalse("Double punctuation bug in '$finalText'", finalText.contains("。."))
            assertFalse("Trailing ASCII dot after CJK in '$finalText'", finalText.endsWith(".") && !finalText.endsWith("..."))
            assertTrue("onTranscriptDelta mismatch", deltaText == finalText)
        } finally {
            engine.free()
        }
    }

    private fun readWavPcm16Bytes(wavFile: File): ByteArray {
        val bytes = wavFile.readBytes()
        require(bytes.size > 44) { "Invalid WAV: ${wavFile.absolutePath}" }
        // Locate "data" chunk properly (in case WAV has extra metadata chunks)
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = ByteBuffer.wrap(bytes, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (id == "data") {
                val end = minOf(bytes.size, pos + 8 + size)
                return bytes.copyOfRange(pos + 8, end)
            }
            pos += 8 + size + (size and 1)
        }
        return bytes.copyOfRange(44, bytes.size)
    }
}
