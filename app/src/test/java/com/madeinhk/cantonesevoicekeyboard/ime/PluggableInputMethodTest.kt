package com.madeinhk.cantonesevoicekeyboard.ime

import com.madeinhk.cantonesevoicekeyboard.KeyboardEditor
import com.madeinhk.cantonesevoicekeyboard.KeyboardSettings
import com.madeinhk.cantonesevoicekeyboard.KeyboardSubtypes
import com.madeinhk.cantonesevoicekeyboard.quick.QuickCandidate
import com.madeinhk.cantonesevoicekeyboard.quick.QuickCandidateEngine
import com.madeinhk.cantonesevoicekeyboard.quick.QuickInputCoordinator
import com.madeinhk.cantonesevoicekeyboard.quick.QuickPersonalization
import com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardKeyKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluggableInputMethodTest {

    private class FakeEditor : KeyboardEditor {
        var composing = ""
        val committed = mutableListOf<String>()
        override fun setComposingText(text: String) { composing = text }
        override fun finishComposingText() { composing = "" }
        override fun commitText(text: String) {
            committed += text
            composing = ""
        }
        override fun getTextBeforeCursor(length: Int): String = committed.joinToString("") + composing
        override fun getTextAfterCursor(length: Int): String = ""
        override fun deleteSelectionOrPreviousCharacter() {}
        override fun sendEnter() {}
    }

    @Test
    fun registryExposesQuickWithExpectedVariantsAndRadicals() {
        val quick = InputMethodRegistry.findById(KeyboardSettings.LAYOUT_QUICK)
        assertEquals(QuickMethodSpec, quick)
        assertEquals(QuickMethodSpec, InputMethodRegistry.findBySubtypeId(KeyboardSubtypes.QUICK))
        assertEquals(QuickMethodSpec, InputMethodRegistry.findByTableId(3))
        assertEquals(QuickMethodSpec, InputMethodRegistry.findByTableId(5))
        assertTrue(QuickMethodSpec.supportsTableId(3))
        assertTrue(QuickMethodSpec.supportsTableId(5))
        assertFalse(QuickMethodSpec.supportsTableId(10))
        val layout = QuickMethodSpec.layout as KeyboardLayoutSpec.Qwerty
        assertEquals("手", layout.keySubLabels["q"])
        assertEquals("一", layout.keySubLabels["m"])
    }

    @Test
    fun codeTableMetaSpecSerializesExpectedJson() {
        val meta = CodeTableMetaSpec(
            maxCodeLen = 32,
            completeCodeLen = null,
            prefixMatch = true,
            wildcardChar = '*',
            caseFoldAscii = false,
            allowedChars = "12345*",
        )
        val json = JSONObject(meta.toJson())
        assertEquals(32, json.getInt("maxCodeLen"))
        assertFalse(json.has("completeCodeLen"))
        assertTrue(json.getBoolean("prefixMatch"))
        assertEquals("*", json.getString("wildcardChar"))
        assertFalse(json.getBoolean("caseFoldAscii"))
        assertEquals("12345*", json.getString("allowedChars"))
    }

    @Test
    fun coordinatorSupportsCangjieSpecWithLongCodesAndSpaceCommit() {
        val cangjieSpec = TableInputMethodSpec(
            id = "cangjie",
            subtypeId = 1004,
            layout = KeyboardLayoutSpec.Qwerty(idPrefix = "cangjie", keySubLabels = CangjieRadicalLabels),
            variants = listOf(
                CodeTableVariant(tableId = 10, label = "3", assetPath = "cangjie/cangjie3.ctbl"),
                CodeTableVariant(tableId = 11, label = "5", assetPath = "cangjie/cangjie5.ctbl"),
            ),
            defaultTableId = 10,
            allowedKeys = ('a'..'z').toSet(),
            maxSingleCharCodeLength = 5,
            supportsBilingualEnglish = true,
            supportsSwipe = true,
            spaceBehavior = SpaceKeyBehavior.CommitFirstCandidateOrSpace,
        )

        var lastLookup: Pair<Int, String>? = null
        val engine = object : QuickCandidateEngine {
            override fun candidates(version: Int, code: String, left: String, right: String): List<QuickCandidate> {
                lastLookup = version to code
                return if (code == "aaa") listOf(QuickCandidate("晶", 0)) else emptyList()
            }
        }

        val editor = FakeEditor()
        val personalization = QuickPersonalization(file = null, io = { it.run() })
        val coordinator = QuickInputCoordinator(
            engineLoader = { engine },
            editor = editor,
            initialVersion = 10,
            personalization = personalization,
            initialSpec = cangjieSpec,
        )

        coordinator.onKey("a")
        coordinator.onKey("a")
        coordinator.onKey("a")
        assertEquals(10 to "aaa", lastLookup)
        assertTrue(coordinator.hasChineseCodeMatch())

        coordinator.onSpace()
        assertEquals(listOf("晶"), editor.committed)
        assertFalse(coordinator.hasActiveInput())

        // Switching variant within the custom spec works without hardcoded 3|5 checks.
        coordinator.setVersion(11)
        coordinator.onKey("a")
        assertEquals(11 to "a", lastLookup)
    }

    @Test
    fun coordinatorSupportsStrokeGridSpecWithDigitsAndWildcard() {
        val strokeSpec = TableInputMethodSpec(
            id = "stroke",
            subtypeId = 1005,
            layout = KeyboardLayoutSpec.Grid(
                idPrefix = "stroke",
                rows = listOf(
                    listOf(
                        GridKeySpec("stroke.1", "一", keyCode = "1"),
                        GridKeySpec("stroke.2", "丨", keyCode = "2"),
                        GridKeySpec("stroke.3", "丿", keyCode = "3"),
                    ),
                    listOf(
                        GridKeySpec("stroke.4", "丶", keyCode = "4"),
                        GridKeySpec("stroke.5", "乙", keyCode = "5"),
                        GridKeySpec("stroke.wild", "？", keyCode = "*"),
                        GridKeySpec("stroke.del", "", kind = KeyboardKeyKind.Delete, isModifierStyle = true),
                    ),
                ),
            ),
            variants = listOf(
                CodeTableVariant(
                    tableId = 20,
                    label = "Stroke",
                    assetPath = "stroke/stroke.ctbl",
                    meta = CodeTableMetaSpec(
                        maxCodeLen = 32,
                        prefixMatch = true,
                        wildcardChar = '*',
                        caseFoldAscii = false,
                        allowedChars = "12345*",
                    ),
                ),
            ),
            defaultTableId = 20,
            allowedKeys = setOf('1', '2', '3', '4', '5', '*'),
            caseFoldAscii = false,
            maxSingleCharCodeLength = 32,
            supportsBilingualEnglish = false,
            supportsSwipe = false,
            spaceBehavior = SpaceKeyBehavior.CommitFirstCandidateOrSpace,
        )

        var lastLookup: Pair<Int, String>? = null
        val engine = object : QuickCandidateEngine {
            override fun candidates(version: Int, code: String, left: String, right: String): List<QuickCandidate> {
                lastLookup = version to code
                return when (code) {
                    "1*" -> listOf(QuickCandidate("十", 0), QuickCandidate("大", 1))
                    else -> emptyList()
                }
            }
        }

        val editor = FakeEditor()
        val coordinator = QuickInputCoordinator(
            engineLoader = { engine },
            editor = editor,
            initialVersion = 20,
            initialSpec = strokeSpec,
        )

        coordinator.onKey("1")
        coordinator.onKey("*")
        assertEquals(20 to "1*", lastLookup)
        assertEquals("1*", editor.composing)

        // Space selects the top stroke candidate.
        coordinator.onSpace()
        assertEquals(listOf("十"), editor.committed)

        // Non-stroke keys (e.g. punctuation or ASCII letters) are not treated as stroke codes.
        coordinator.onKey("，")
        assertEquals(listOf("十", "，"), editor.committed)
        assertFalse(coordinator.hasActiveInput())
    }

    @Test
    fun bilingualEnglishAndSwipeRequireCompatibleQwertyLayout() {
        val gridSpecWithFlagsTrue = TableInputMethodSpec(
            id = "stroke",
            subtypeId = 1005,
            layout = KeyboardLayoutSpec.Grid(
                idPrefix = "stroke",
                rows = listOf(listOf(GridKeySpec("stroke.1", "一", keyCode = "1"))),
            ),
            variants = listOf(CodeTableVariant(tableId = 20, label = "Stroke", assetPath = "stroke/stroke.ctbl")),
            defaultTableId = 20,
            allowedKeys = setOf('1', '2', '3', '4', '5', '*'),
            caseFoldAscii = false,
            supportsBilingualEnglish = true,
            supportsSwipe = true,
        )
        assertFalse(gridSpecWithFlagsTrue.isBilingualLayoutCompatible)
        assertFalse(gridSpecWithFlagsTrue.bilingualEnglishEnabled)
        assertFalse(gridSpecWithFlagsTrue.swipeSupported)

        val qwertyWithoutBilingual = QuickMethodSpec.copy(supportsBilingualEnglish = false)
        assertTrue(qwertyWithoutBilingual.isBilingualLayoutCompatible)
        assertFalse(qwertyWithoutBilingual.bilingualEnglishEnabled)
        assertTrue(qwertyWithoutBilingual.swipeSupported)

        assertTrue(QuickMethodSpec.isBilingualLayoutCompatible)
        assertTrue(QuickMethodSpec.bilingualEnglishEnabled)
        assertTrue(QuickMethodSpec.swipeSupported)
    }

    @Test
    fun dispatchKeyboardTextUsesTableKeyPredicate() {
        val quickKeys = mutableListOf<String>()
        val committed = mutableListOf<String>()
        val strokeAccepts: (String) -> Boolean = { it.length == 1 && it[0] in setOf('1', '2', '3', '4', '5', '*') }

        com.madeinhk.cantonesevoicekeyboard.ui.keyboard.dispatchKeyboardText(
            mode = com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardInputMode.Quick,
            text = "1",
            onQuickKey = { quickKeys += it },
            onCommitText = { committed += it },
            acceptsTableKey = strokeAccepts,
        )
        com.madeinhk.cantonesevoicekeyboard.ui.keyboard.dispatchKeyboardText(
            mode = com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardInputMode.Quick,
            text = "*",
            onQuickKey = { quickKeys += it },
            onCommitText = { committed += it },
            acceptsTableKey = strokeAccepts,
        )
        com.madeinhk.cantonesevoicekeyboard.ui.keyboard.dispatchKeyboardText(
            mode = com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardInputMode.Quick,
            text = "，",
            onQuickKey = { quickKeys += it },
            onCommitText = { committed += it },
            acceptsTableKey = strokeAccepts,
        )

        assertEquals(listOf("1", "*"), quickKeys)
        assertEquals(listOf("，"), committed)
    }
}
