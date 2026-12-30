package com.madeinhk.cantonesevoicekeyboard

import com.madeinhk.cantonesevoicekeyboard.ime.JyutpingMethodSpec
import com.madeinhk.cantonesevoicekeyboard.quick.QuickCandidate
import com.madeinhk.cantonesevoicekeyboard.quick.QuickCandidateEngine
import com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardInputMode
import com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardKeyKind
import com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardToolbarContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * End-to-end input-sequence tests for Jyutping (粵拼), backed by the real packaged
 * CTBL v2 code table (`app/src/main/assets/jyutping/jyutping.ctbl`).
 */
class JyutpingEndToEndScenarioTest {

    private class SegmentedJyutpingTable(bytes: ByteArray) {
        private val exactMap: Map<String, List<String>>

        init {
            require(bytes.size >= 16 && String(bytes, 0, 4, Charsets.US_ASCII) == "CTBL")
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            buf.position(4)
            require(buf.int == 2) { "Expected CTBL v2 for jyutping.ctbl" }
            val count = buf.int
            val poolOffset = buf.int
            val map = LinkedHashMap<String, List<String>>(count)
            repeat(count) {
                val codeOff = buf.int
                val codeLen = buf.int
                val valOff = buf.int
                val valLen = buf.int
                val code = String(bytes, poolOffset + codeOff, codeLen, Charsets.UTF_8)
                val vals = String(bytes, poolOffset + valOff, valLen, Charsets.UTF_8)
                    .split('\u0000')
                    .filter(String::isNotEmpty)
                map[code] = vals
            }
            exactMap = map
        }

        fun lookup(rawCode: String): List<String> {
            val code = rawCode.lowercase()
            if (code.isEmpty()) return emptyList()
            // Direct single-syllable lookup
            exactMap[code]?.let { return it }
            // Greedy DP segmentation over syllables up to 6 letters (matching Rust segmented lattice)
            val n = code.length
            val dp = Array<List<String>?>(n + 1) { null }
            dp[0] = listOf("")
            for (end in 1..n) {
                val minStart = (end - 6).coerceAtLeast(0)
                val phrases = LinkedHashSet<String>()
                for (start in minStart until end) {
                    val prefixes = dp[start] ?: continue
                    val seg = exactMap[code.substring(start, end)] ?: continue
                    for (p in prefixes.take(12)) {
                        for (c in seg.take(12)) {
                            phrases += p + c
                            if (phrases.size >= 100) break
                        }
                        if (phrases.size >= 100) break
                    }
                }
                if (phrases.isNotEmpty()) dp[end] = phrases.toList()
            }
            return dp[n].orEmpty()
        }
    }

    private fun loadJyutpingEngine(): QuickCandidateEngine {
        val candidates = listOf(
            File("src/main/assets/jyutping/jyutping.ctbl"),
            File("app/src/main/assets/jyutping/jyutping.ctbl"),
        )
        val file = candidates.firstOrNull(File::exists)
            ?: error("Could not locate jyutping/jyutping.ctbl")
        val table = SegmentedJyutpingTable(file.readBytes())
        return object : QuickCandidateEngine {
            override fun candidates(version: Int, code: String, left: String, right: String): List<QuickCandidate> =
                if (version == KeyboardSettings.JYUTPING_TABLE_ID) {
                    table.lookup(code).mapIndexed { i, text -> QuickCandidate(text, i) }
                } else {
                    emptyList()
                }
        }
    }

    @Test
    fun jyutpingRealTableEndToEndSingleAndMultiSyllableSequence() {
        KeyboardScenario(
            initialMode = KeyboardInputMode.Quick,
            clipboardText = null,
            quickEngine = loadJyutpingEngine(),
            englishEngine = ScenarioEnglishEngine(),
            tableSpec = JyutpingMethodSpec,
        ).use { s ->
            s.enabledLayouts = setOf(KeyboardSettings.LAYOUT_JYUTPING, KeyboardSettings.LAYOUT_ENGLISH)
            s.autocorrectLayouts = setOf(KeyboardSettings.LAYOUT_JYUTPING, KeyboardSettings.LAYOUT_ENGLISH)
            s.start()

            assertEquals(KeyboardSettings.LAYOUT_JYUTPING, s.snapshot().activeTableMethodId)
            assertTrue("Jyutping QWERTY layout supports swipe", s.snapshot().swipeEnabled)

            // Single syllable "ngo" -> 我 (with mid-code backspace recovery)
            s.type("ngox")
            s.press(KeyboardKeyKind.Delete)
            assertEquals("ngo", s.editor.composing)
            val ngoCands = s.snapshot().quickCandidates.map { it.text }
            assertTrue("Expected 我 for Jyutping 'ngo', got $ngoCands", "我" in ngoCands)
            assertEquals(KeyboardToolbarContent.Candidates, s.snapshot().toolbar())
            s.choose("我")
            assertEquals("我", s.editor.text)

            // Multi-syllable "neihou" -> 你好
            s.type("neihou")
            val neihouCands = s.snapshot().quickCandidates.map { it.text }
            assertTrue("Expected 你好 for Jyutping 'neihou', got $neihouCands", "你好" in neihouCands)
            s.choose("你好")

            // Multi-syllable "hoenggong" -> 香港
            s.type("hoenggong")
            val hkCands = s.snapshot().quickCandidates.map { it.text }
            assertTrue("Expected 香港 for Jyutping 'hoenggong', got $hkCands", "香港" in hkCands)
            s.choose("香港")

            // Smart Chinese punctuation
            s.type(",")
            assertEquals("我你好香港，", s.editor.text)
            assertEquals("", s.editor.composing)
        }
    }

    @Test
    fun jyutpingSubtypeSelectionAndStartupFallbackWork() {
        KeyboardScenario(
            initialMode = KeyboardInputMode.Quick,
            clipboardText = null,
            quickEngine = loadJyutpingEngine(),
        ).use { s ->
            s.enabledLayouts = setOf(KeyboardSettings.LAYOUT_JYUTPING)
            s.start()
            assertEquals(KeyboardSettings.LAYOUT_JYUTPING, s.snapshot().activeTableMethodId)
            assertTrue(s.snapshot().swipeEnabled)

            // Space commits top Jyutping candidate
            s.type("nei")
            val first = s.snapshot().quickCandidates.first().text
            s.press(KeyboardKeyKind.Space)
            assertEquals(first, s.editor.text)
            assertEquals("", s.editor.composing)
        }
    }
}
