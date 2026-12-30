package com.madeinhk.cantonesevoicekeyboard

import com.madeinhk.cantonesevoicekeyboard.ime.CodeTableVariant
import com.madeinhk.cantonesevoicekeyboard.ime.GridKeySpec
import com.madeinhk.cantonesevoicekeyboard.ime.KeyboardLayoutSpec
import com.madeinhk.cantonesevoicekeyboard.ime.SpaceKeyBehavior
import com.madeinhk.cantonesevoicekeyboard.ime.TableInputMethodSpec
import com.madeinhk.cantonesevoicekeyboard.quick.QuickCandidate
import com.madeinhk.cantonesevoicekeyboard.quick.QuickCandidateEngine
import com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardInputMode
import com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardKeyKind
import com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardToolbarContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * End-to-end input-sequence tests backed by the real packaged Quick 3 / Quick 5 code tables
 * (`app/src/main/assets/quick/quick3.bin` and `quick5.bin`), driving production
 * [KeyboardSessionController] and [KeyboardScreenInputReceiver] via [KeyboardScenario].
 */
class QuickEndToEndScenarioTest {

    private class BinaryQuickTable(bytes: ByteArray) {
        private val buckets: List<List<String>>

        init {
            require(bytes.size >= 703 * 4) { "Invalid Quick table size: ${bytes.size}" }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            val offsets = IntArray(703) { buf.int }
            val poolOffset = 703 * 4
            val poolSize = bytes.size - poolOffset
            require(offsets[0] == 0 && offsets[702] == poolSize) { "Invalid Quick table offsets" }
            buckets = List(702) { i ->
                val start = offsets[i]
                val end = offsets[i + 1]
                if (end <= start) {
                    emptyList()
                } else {
                    val text = String(bytes, poolOffset + start, end - start, Charsets.UTF_8)
                    val out = mutableListOf<String>()
                    var idx = 0
                    while (idx < text.length) {
                        val cp = text.codePointAt(idx)
                        out += String(Character.toChars(cp))
                        idx += Character.charCount(cp)
                    }
                    out
                }
            }
        }

        fun lookup(code: String): List<String> {
            val lower = code.lowercase()
            if (lower.isEmpty() || lower.length > 2 || !lower.all { it in 'a'..'z' }) return emptyList()
            val index = if (lower.length == 1) {
                lower[0] - 'a'
            } else {
                26 + (lower[0] - 'a') * 26 + (lower[1] - 'a')
            }
            return buckets[index]
        }
    }

    private fun loadAssetBytes(relativePath: String): ByteArray {
        val candidates = listOf(
            File("src/main/assets/$relativePath"),
            File("app/src/main/assets/$relativePath"),
        )
        val file = candidates.firstOrNull(File::exists)
            ?: error("Could not locate asset $relativePath from ${File(".").absolutePath}")
        return file.readBytes()
    }

    private fun realQuickEngine(): QuickCandidateEngine {
        val quick3 = BinaryQuickTable(loadAssetBytes("quick/quick3.bin"))
        val quick5 = BinaryQuickTable(loadAssetBytes("quick/quick5.bin"))
        return object : QuickCandidateEngine {
            override fun candidates(version: Int, code: String, left: String, right: String): List<QuickCandidate> {
                val table = if (version == 5) quick5 else quick3
                return table.lookup(code).mapIndexed { i, text -> QuickCandidate(text, i) }
            }
        }
    }

    @Test
    fun quick3RealCodeTableEndToEndSentenceAndBilingualSequence() {
        KeyboardScenario(
            initialMode = KeyboardInputMode.Quick,
            clipboardText = null,
            quickEngine = realQuickEngine(),
            englishEngine = ScenarioEnglishEngine(),
        ).use { s ->
            s.start()

            // "hi" -> 我
            s.type("hi")
            assertEquals("hi", s.editor.composing)
            val hiCandidates = s.snapshot().quickCandidates.map { it.text }
            assertTrue("Expected 我 in Quick 3 candidates for 'hi', got $hiCandidates", "我" in hiCandidates)
            assertEquals(KeyboardToolbarContent.Candidates, s.snapshot().toolbar())
            s.choose("我")
            assertEquals("我", s.editor.text)
            assertEquals("", s.editor.composing)

            // "of" -> 你 (with mid-code backspace recovery: "om" -> backspace -> "f")
            s.type("om")
            s.press(KeyboardKeyKind.Delete)
            assertEquals("o", s.editor.composing)
            s.type("f")
            val ofCandidates = s.snapshot().quickCandidates.map { it.text }
            assertTrue("Expected 你 in Quick 3 candidates for 'of', got $ofCandidates", "你" in ofCandidates)
            s.choose("你")
            assertEquals("我你", s.editor.text)

            // "vd" -> 好
            s.type("vd")
            val vdCandidates = s.snapshot().quickCandidates.map { it.text }
            assertTrue("Expected 好 in Quick 3 candidates for 'vd', got $vdCandidates", "好" in vdCandidates)
            s.choose("好")

            // Smart Chinese punctuation after Chinese text
            s.type(",")
            assertEquals("我你好，", s.editor.text)

            // Bilingual English typing on Quick (compatible QWERTY layout)
            s.type("hello")
            s.press(KeyboardKeyKind.Space)
            assertEquals("我你好，hello ", s.editor.text)
            assertEquals("", s.editor.composing)
            assertTrue(s.snapshot().swipeEnabled)
        }
    }

    @Test
    fun quick5RealCodeTableServesExpectedCandidatesAfterVersionSwitch() {
        KeyboardScenario(
            initialMode = KeyboardInputMode.Quick,
            clipboardText = null,
            quickEngine = realQuickEngine(),
        ).use { s ->
            s.quickVersion = 5
            s.start()

            // "hi" -> 我 in Quick 5 as well
            s.type("hi")
            val hiCandidates = s.snapshot().quickCandidates.map { it.text }
            assertTrue("Expected 我 in Quick 5 candidates for 'hi', got $hiCandidates", "我" in hiCandidates)
            s.choose("我")

            // "of" -> 係 in Quick 5
            s.type("of")
            val ofCandidates = s.snapshot().quickCandidates.map { it.text }
            assertTrue("Expected 係 in Quick 5 candidates for 'of', got $ofCandidates", "係" in ofCandidates)
            s.choose("係")

            assertEquals("我係", s.editor.text)
            assertEquals("", s.editor.composing)
        }
    }

    @Test
    fun nonQwertyGridInputMethodEndToEndSequenceDisablesBilingualAndCommitsOnSpace() {
        val strokeSpec = TableInputMethodSpec(
            id = "stroke_e2e",
            subtypeId = 1099,
            layout = KeyboardLayoutSpec.Grid(
                idPrefix = "stroke",
                rows = listOf(
                    listOf(
                        GridKeySpec("stroke.1", "一", keyCode = "1"),
                        GridKeySpec("stroke.2", "丨", keyCode = "2"),
                    ),
                ),
            ),
            variants = listOf(CodeTableVariant(tableId = 20, label = "Stroke", assetPath = "stroke/stroke.ctbl")),
            defaultTableId = 20,
            allowedKeys = setOf('1', '2', '3', '4', '5', '*'),
            caseFoldAscii = false,
            maxSingleCharCodeLength = 32,
            supportsBilingualEnglish = true, // Must be ignored because Grid is not QWERTY
            supportsSwipe = true,
            spaceBehavior = SpaceKeyBehavior.CommitFirstCandidateOrSpace,
        )
        val strokeEngine = object : QuickCandidateEngine {
            override fun candidates(version: Int, code: String, left: String, right: String): List<QuickCandidate> =
                when (code) {
                    "1" -> listOf(QuickCandidate("一", 0))
                    "12" -> listOf(QuickCandidate("十", 0), QuickCandidate("干", 1))
                    else -> emptyList()
                }
        }
        KeyboardScenario(
            initialMode = KeyboardInputMode.Quick,
            clipboardText = null,
            quickEngine = strokeEngine,
            englishEngine = ScenarioEnglishEngine(),
            tableSpec = strokeSpec,
        ).use { s ->
            s.enabledLayouts = setOf(strokeSpec.id)
            s.start()
            assertFalse("Swipe must be disabled on non-QWERTY Grid layout", s.snapshot().swipeEnabled)

            s.type("12")
            assertEquals("12", s.editor.composing)
            assertEquals(listOf("十", "干"), s.snapshot().quickCandidates.map { it.text })

            // Space selects the top Chinese candidate rather than committing English literal "12 ".
            s.press(KeyboardKeyKind.Space)
            assertEquals("十", s.editor.text)
            assertEquals("", s.editor.composing)
        }
    }
}
