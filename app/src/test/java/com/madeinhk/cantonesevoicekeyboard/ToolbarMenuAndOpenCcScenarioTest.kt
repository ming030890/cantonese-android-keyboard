package com.madeinhk.cantonesevoicekeyboard

import com.madeinhk.cantonesevoicekeyboard.opencc.ChineseScriptConverter
import com.madeinhk.cantonesevoicekeyboard.quick.QuickCandidate
import com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardInputMode
import com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardKeyKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolbarMenuAndOpenCcScenarioTest {
    private class FakeScriptConverter : ChineseScriptConverter {
        private val t2s = mapOf(
            "廣東話" to "广东话",
            "係" to "系",
            "邊" to "边",
            "度" to "度",
            "乾" to "干",
            "乾淨" to "干净",
            "語言" to "语言",
            "輸入法" to "输入法",
        )
        private val s2t = t2s.entries.associate { (k, v) -> v to k }

        override fun toSimplified(text: String): String =
            t2s[text] ?: text.map { ch -> t2s[ch.toString()] ?: ch.toString() }.joinToString("")

        override fun toTraditional(text: String): String =
            s2t[text] ?: text.map { ch -> s2t[ch.toString()] ?: ch.toString() }.joinToString("")
    }

    @Test
    fun toolbarMenuToggleNeverOpensSettingsAndAutoClosesOnTyping() {
        KeyboardScenario(
            initialMode = KeyboardInputMode.Quick,
            scriptConverter = FakeScriptConverter(),
        ).use { s ->
            s.start()
            assertFalse(s.toolbarMenuOpen)
            assertEquals(0, s.settingsOpenedCount)

            // Mistapping far-left toolbar menu expands in-keyboard menu without leaving the app
            s.press(KeyboardKeyKind.ToolbarMenu)
            assertTrue(s.toolbarMenuOpen)
            assertEquals(0, s.settingsOpenedCount)

            // Typing any key auto-closes the toolbar menu
            s.type("o")
            assertFalse(s.toolbarMenuOpen)
            assertEquals(0, s.settingsOpenedCount)

            // Explicit Settings press inside menu opens settings and closes menu
            s.press(KeyboardKeyKind.ToolbarMenu)
            assertTrue(s.toolbarMenuOpen)
            s.press(KeyboardKeyKind.Settings)
            assertFalse(s.toolbarMenuOpen)
            assertEquals(1, s.settingsOpenedCount)
        }
    }

    @Test
    fun simplifiedToggleConvertsCandidatesCommitAndPredictionContext() {
        val converter = FakeScriptConverter()
        KeyboardScenario(
            initialMode = KeyboardInputMode.Quick,
            scriptConverter = converter,
        ).use { s ->
            s.engine.lookup = { _, code, _, _ ->
                if (code == "of") {
                    listOf(QuickCandidate("廣東話", 0), QuickCandidate("係", 1), QuickCandidate("English", 2))
                } else emptyList()
            }
            s.engine.predict = { left, _, _ ->
                if (left.endsWith("廣東話")) {
                    listOf(QuickCandidate("輸入法", 0), QuickCandidate("語言", 1))
                } else emptyList()
            }
            s.start()

            // Default is Traditional HK
            assertFalse(s.snapshot().simplifiedOutput)
            s.type("of")
            assertEquals(listOf("廣東話", "係", "English"), s.snapshot().quickCandidates.map { it.text })

            // Toggle to Simplified via menu
            s.press(KeyboardKeyKind.ToolbarMenu)
            assertTrue(s.toolbarMenuOpen)
            s.press(KeyboardKeyKind.ToggleScript)
            assertTrue(s.snapshot().simplifiedOutput)
            assertTrue(s.simplifiedOutputEnabled)
            // Menu stays open so user sees active state flip; candidates immediately refresh to Simplified
            assertTrue(s.toolbarMenuOpen)
            assertEquals(listOf("广东话", "系", "English"), s.snapshot().quickCandidates.map { it.text })

            // Selecting a Simplified candidate commits Simplified text and auto-closes menu
            s.choose("广东话")
            assertFalse(s.toolbarMenuOpen)
            assertEquals("广东话", s.editor.text)

            // Next-word predictions convert Simplified left context -> Traditional for LM, then Simplified for display
            assertEquals(listOf("输入法", "语言"), s.snapshot().quickCandidates.map { it.text })

            // Toggle back to Traditional restores Traditional predictions
            s.press(KeyboardKeyKind.ToolbarMenu)
            s.press(KeyboardKeyKind.ToggleScript)
            assertFalse(s.snapshot().simplifiedOutput)
            assertFalse(s.simplifiedOutputEnabled)
        }
    }

    @Test
    fun emptyFieldShowsIdleToolbarInsteadOfStartOfSentencePredictions() {
        KeyboardScenario(
            initialText = "",
            clipboardText = null,
            initialMode = KeyboardInputMode.Quick,
        ).use { s ->
            s.start()
            assertEquals(emptyList<String>(), s.snapshot().quickCandidates.map { it.text })
            assertEquals(com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardToolbarContent.Empty, s.snapshot().toolbar())

            // Once a character is committed, follow-up predictions take over
            s.type("of")
            s.choose("你")
            assertEquals(listOf("好", "哋"), s.snapshot().quickCandidates.map { it.text })
            assertEquals(com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardToolbarContent.Candidates, s.snapshot().toolbar())
        }
    }
}
