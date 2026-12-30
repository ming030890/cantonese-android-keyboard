package com.madeinhk.cantonesevoicekeyboard

import com.madeinhk.cantonesevoicekeyboard.ime.CangjieMethodSpec
import com.madeinhk.cantonesevoicekeyboard.ime.StrokeMethodSpec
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
 * End-to-end input-sequence tests for Cangjie 5 (倉頡) and Stroke (筆畫), backed by the real
 * packaged CTBL v1 code tables (`cangjie/cangjie5.ctbl` and `stroke/stroke.ctbl`).
 */
class CangjieAndStrokeEndToEndScenarioTest {

    private class CtblTable(
        bytes: ByteArray,
        private val prefixMatch: Boolean = true,
        private val wildcardChar: Char? = null,
        private val caseFoldAscii: Boolean = true,
        private val maxPrefixCandidates: Int = 64,
    ) {
        private data class Entry(val code: String, val candidates: List<String>)
        private val entries: List<Entry>

        init {
            require(bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "CTBL") {
                "Invalid CTBL header"
            }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            buf.position(4)
            val version = buf.int
            val count = buf.int
            val list = ArrayList<Entry>(count)
            when (version) {
                1 -> repeat(count) {
                    val codeLen = buf.short.toInt() and 0xFFFF
                    val codeBytes = ByteArray(codeLen)
                    buf.get(codeBytes)
                    val code = String(codeBytes, Charsets.UTF_8)
                    val valLen = buf.int
                    val valBytes = ByteArray(valLen)
                    buf.get(valBytes)
                    val vals = String(valBytes, Charsets.UTF_8).split('\u0000').filter(String::isNotEmpty)
                    list += Entry(code, vals)
                }
                2 -> {
                    val poolOffset = buf.int
                    repeat(count) {
                        val codeOff = buf.int
                        val codeLen = buf.int
                        val valOff = buf.int
                        val valLen = buf.int
                        val code = String(bytes, poolOffset + codeOff, codeLen, Charsets.UTF_8)
                        val vals = String(bytes, poolOffset + valOff, valLen, Charsets.UTF_8)
                            .split('\u0000')
                            .filter(String::isNotEmpty)
                        list += Entry(code, vals)
                    }
                }
                else -> error("Unsupported CTBL version: $version")
            }
            entries = list
        }

        fun lookup(rawCode: String): List<String> {
            val code = if (caseFoldAscii) rawCode.lowercase() else rawCode
            if (code.isEmpty()) return emptyList()
            val out = LinkedHashSet<String>()
            if (wildcardChar != null && code.contains(wildcardChar)) {
                val exactLen = mutableListOf<String>()
                val longer = mutableListOf<String>()
                for (e in entries) {
                    if (e.code.length < code.length || (!prefixMatch && e.code.length != code.length)) continue
                    var matched = true
                    for (i in code.indices) {
                        if (code[i] != wildcardChar && code[i] != e.code[i]) {
                            matched = false
                            break
                        }
                    }
                    if (matched) {
                        val bucket = if (e.code.length == code.length) exactLen else longer
                        bucket += e.candidates
                        if (exactLen.size + longer.size >= maxPrefixCandidates) break
                    }
                }
                out.addAll(exactLen)
                out.addAll(longer)
                return out.take(maxPrefixCandidates)
            }
            // Binary search for exact & prefix matches
            var lo = 0
            var hi = entries.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (entries[mid].code < code) lo = mid + 1 else hi = mid
            }
            if (lo < entries.size && entries[lo].code == code) {
                out.addAll(entries[lo].candidates)
            }
            if (!prefixMatch) return out.toList()
            var i = lo
            while (i < entries.size && entries[i].code.startsWith(code) && out.size < maxPrefixCandidates) {
                if (entries[i].code != code) {
                    out.addAll(entries[i].candidates)
                }
                i++
            }
            return out.take(maxPrefixCandidates)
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

    private fun realCangjieAndStrokeEngine(): QuickCandidateEngine {
        val cangjie5 = CtblTable(
            loadAssetBytes("cangjie/cangjie5.ctbl"),
            prefixMatch = true,
            wildcardChar = null,
            caseFoldAscii = true,
        )
        val stroke = CtblTable(
            loadAssetBytes("stroke/stroke.ctbl"),
            prefixMatch = true,
            wildcardChar = '*',
            caseFoldAscii = false,
        )
        return object : QuickCandidateEngine {
            override fun candidates(version: Int, code: String, left: String, right: String): List<QuickCandidate> {
                val table = when (version) {
                    KeyboardSettings.CANGJIE_TABLE_ID -> cangjie5
                    KeyboardSettings.STROKE_TABLE_ID -> stroke
                    else -> return emptyList()
                }
                return table.lookup(code).mapIndexed { i, text -> QuickCandidate(text, i) }
            }
        }
    }

    @Test
    fun cangjie5RealTableEndToEndInputSequence() {
        KeyboardScenario(
            initialMode = KeyboardInputMode.Quick,
            clipboardText = null,
            quickEngine = realCangjieAndStrokeEngine(),
            englishEngine = ScenarioEnglishEngine(),
            tableSpec = CangjieMethodSpec,
        ).use { s ->
            s.enabledLayouts = setOf(KeyboardSettings.LAYOUT_CANGJIE, KeyboardSettings.LAYOUT_ENGLISH)
            s.autocorrectLayouts = setOf(KeyboardSettings.LAYOUT_CANGJIE, KeyboardSettings.LAYOUT_ENGLISH)
            s.start()

            assertEquals(KeyboardSettings.LAYOUT_CANGJIE, s.snapshot().activeTableMethodId)
            assertTrue("Cangjie QWERTY layout supports swipe", s.snapshot().swipeEnabled)

            // "hqi" -> 我 (3-letter Cangjie code; Space commits first candidate even with English attached)
            s.type("hqi")
            assertEquals("hqi", s.editor.composing)
            val hqiCandidates = s.snapshot().quickCandidates.map { it.text }
            assertTrue("Expected 我 for Cangjie 'hqi', got $hqiCandidates", "我" in hqiCandidates)
            assertEquals(KeyboardToolbarContent.Candidates, s.snapshot().toolbar())
            s.press(KeyboardKeyKind.Space)
            assertEquals(hqiCandidates.first(), s.editor.text)
            assertEquals("", s.editor.composing)
            // Reset to known text for remainder of sentence assertion
            s.editor.text = "我"

            // "onf" -> 你 (with mid-code delete recovery: "onx" -> Delete -> "f")
            s.type("onx")
            s.press(KeyboardKeyKind.Delete)
            assertEquals("on", s.editor.composing)
            s.type("f")
            val onfCandidates = s.snapshot().quickCandidates.map { it.text }
            assertTrue("Expected 你 for Cangjie 'onf', got $onfCandidates", "你" in onfCandidates)
            s.choose("你")
            assertEquals("我你", s.editor.text)

            // "vnd" -> 好
            s.type("vnd")
            val vndCandidates = s.snapshot().quickCandidates.map { it.text }
            assertTrue("Expected 好 for Cangjie 'vnd', got $vndCandidates", "好" in vndCandidates)
            s.choose("好")

            // "aaa" -> 晶 (exact match + prefix check from "a" -> 日, 昌, 晶)
            s.type("a")
            assertEquals("日", s.snapshot().quickCandidates.first().text)
            s.type("aa")
            assertTrue("Expected 晶 for Cangjie 'aaa'", "晶" in s.snapshot().quickCandidates.map { it.text })
            s.choose("晶")

            // Smart Chinese punctuation
            s.type(",")
            assertEquals("我你好晶，", s.editor.text)
            assertEquals("", s.editor.composing)
        }
    }

    @Test
    fun strokeRealTableEndToEndInputSequenceAndBilingualDisabled() {
        KeyboardScenario(
            initialMode = KeyboardInputMode.Quick,
            clipboardText = null,
            quickEngine = realCangjieAndStrokeEngine(),
            englishEngine = ScenarioEnglishEngine(),
            tableSpec = StrokeMethodSpec,
        ).use { s ->
            s.enabledLayouts = setOf(KeyboardSettings.LAYOUT_STROKE)
            s.autocorrectLayouts = setOf(KeyboardSettings.LAYOUT_STROKE) // Must be ignored for non-QWERTY Grid
            s.start()

            assertEquals(KeyboardSettings.LAYOUT_STROKE, s.snapshot().activeTableMethodId)
            assertFalse("Stroke Grid layout must disable swipe", s.snapshot().swipeEnabled)

            // "1" -> 一 (Space selects first candidate; Chinese punctuation remains active while composing Stroke)
            s.type("1")
            assertEquals("1", s.editor.composing)
            assertEquals(true, s.snapshot().chinesePunctuation)
            assertEquals("一", s.snapshot().quickCandidates.first().text)
            s.press(KeyboardKeyKind.Space)
            assertEquals("一", s.editor.text)
            assertEquals("", s.editor.composing)

            // "12" -> 十
            s.type("12")
            val tenCandidates = s.snapshot().quickCandidates.map { it.text }
            assertTrue("Expected 十 for Stroke '12', got $tenCandidates", "十" in tenCandidates)
            s.choose("十")
            assertEquals("一十", s.editor.text)

            // "34" -> 人 (with backspace recovery: "35" -> Delete -> "4")
            s.type("35")
            s.press(KeyboardKeyKind.Delete)
            assertEquals("3", s.editor.composing)
            s.type("4")
            val personCandidates = s.snapshot().quickCandidates.map { it.text }
            assertTrue("Expected 人 for Stroke '34', got $personCandidates", "人" in personCandidates)
            s.choose("人")
            assertEquals("一十人", s.editor.text)

            // Wildcard "1*1" -> matches 三 / 王 / 土 etc.
            s.type("1*1")
            val wildCandidates = s.snapshot().quickCandidates.map { it.text }
            assertTrue("Expected 三 or 王 for Stroke wildcard '1*1', got $wildCandidates", "三" in wildCandidates || "王" in wildCandidates)
            s.choose(wildCandidates.first())

            // Direct punctuation key on Stroke pad commits immediately
            s.type("！")
            assertTrue(s.editor.text.startsWith("一十人"))
            assertTrue(s.editor.text.endsWith("！"))
            assertEquals("", s.editor.composing)
        }
    }

    @Test
    fun systemSubtypeSelectionSwitchesBetweenQuickCangjieAndStroke() {
        KeyboardScenario(
            initialMode = KeyboardInputMode.Quick,
            clipboardText = null,
            quickEngine = realCangjieAndStrokeEngine(),
        ).use { s ->
            s.enabledLayouts = setOf(
                KeyboardSettings.LAYOUT_QUICK,
                KeyboardSettings.LAYOUT_CANGJIE,
                KeyboardSettings.LAYOUT_STROKE,
            )
            s.start()
            assertEquals(KeyboardSettings.LAYOUT_QUICK, s.snapshot().activeTableMethodId)

            s.controller.onSystemSubtypeSelected(KeyboardSubtypes.CANGJIE)
            assertEquals(KeyboardSettings.LAYOUT_CANGJIE, s.snapshot().activeTableMethodId)
            assertTrue(s.snapshot().swipeEnabled)

            s.controller.onSystemSubtypeSelected(KeyboardSubtypes.STROKE)
            assertEquals(KeyboardSettings.LAYOUT_STROKE, s.snapshot().activeTableMethodId)
            assertFalse(s.snapshot().swipeEnabled)
        }
    }

    @Test
    fun startupActivatesEnabledStrokeOrCangjieWhenQuickIsDisabled() {
        KeyboardScenario(
            initialMode = KeyboardInputMode.Quick,
            clipboardText = null,
            quickEngine = realCangjieAndStrokeEngine(),
        ).use { s ->
            // Quick is NOT enabled; only Stroke is enabled.
            s.enabledLayouts = setOf(KeyboardSettings.LAYOUT_STROKE)
            s.start()
            assertEquals(KeyboardSettings.LAYOUT_STROKE, s.snapshot().activeTableMethodId)
            assertFalse(s.snapshot().swipeEnabled)
        }
    }
}
