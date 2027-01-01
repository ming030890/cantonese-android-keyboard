package com.madeinhk.cantonesevoicekeyboard

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.madeinhk.cantonesevoicekeyboard.opencc.NativeOpenCc
import com.madeinhk.cantonesevoicekeyboard.quick.NativeQuickEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Checks the installed asset, native bindings, conversion correctness and candidate conversion cost. */
@RunWith(AndroidJUnit4::class)
class OpenCcInstrumentedTest {
    @Test fun packagedConverterAndCandidateLatency() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        NativeOpenCc(context).use { converter ->
            val start = SystemClock.elapsedRealtimeNanos()
            assertEquals("Hello 广东话键盘!", converter.toSimplified("Hello 廣東話鍵盤!"))
            val coldMs = (SystemClock.elapsedRealtimeNanos() - start) / 1e6
            assertEquals("Hello 廣東話鍵盤!", converter.toTraditional("Hello 广东话键盘!"))

            NativeQuickEngine.load(context).use { quick ->
                val labels = listOf("o", "of", "df", "a", "ab").flatMap { code ->
                    quick.previewCandidates(3, code, "廣東話", "").map { it.text }
                }.distinct()
                assertTrue(labels.isNotEmpty())
                assertTrue(labels.any { converter.toSimplified(it) != it })
                val samples = List(20) {
                    val before = SystemClock.elapsedRealtimeNanos()
                    labels.map(converter::toSimplified)
                    (SystemClock.elapsedRealtimeNanos() - before) / 1e6
                }.sorted()
                val editorContext = "广东话键盘，输入法和语言。".repeat(20)
                val contextSamples = List(20) {
                    val before = SystemClock.elapsedRealtimeNanos()
                    converter.toTraditional(editorContext)
                    (SystemClock.elapsedRealtimeNanos() - before) / 1e6
                }.sorted()
                Log.i("OpenCcBenchmark", "coldMs=$coldMs labels=${labels.size} " +
                    "batchMedianMs=${samples[samples.size / 2]} " +
                    "contextChars=${editorContext.length} contextMedianMs=${contextSamples[contextSamples.size / 2]}")
            }
        }
    }
}
