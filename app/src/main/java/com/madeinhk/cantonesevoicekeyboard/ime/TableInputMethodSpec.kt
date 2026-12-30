package com.madeinhk.cantonesevoicekeyboard.ime

import com.madeinhk.cantonesevoicekeyboard.KeyboardSettings
import com.madeinhk.cantonesevoicekeyboard.KeyboardSubtypes
import com.madeinhk.cantonesevoicekeyboard.ui.keyboard.KeyboardKeyKind
import org.json.JSONObject

/** Behavior of the space key while a table-based input method has active composing code. */
enum class SpaceKeyBehavior {
    /** Commit raw composing text followed by a space (Quick bilingual typing behavior). */
    CommitLiteralWithSpace,
    /** Select the first candidate if available; otherwise commit a space (Cangjie / Stroke). */
    CommitFirstCandidateOrSpace,
}

/** Native matching metadata serialized to Rust's `CodeTableMeta` via JNI. */
data class CodeTableMetaSpec(
    val maxCodeLen: Int = 5,
    val completeCodeLen: Int? = null,
    val prefixMatch: Boolean = true,
    val wildcardChar: Char? = null,
    val caseFoldAscii: Boolean = true,
    val allowedChars: String = "abcdefghijklmnopqrstuvwxyz",
    val maxPrefixCandidates: Int = 256,
    val segmentLattice: Boolean = false,
) {
    fun toJson(): String = JSONObject().apply {
        put("maxCodeLen", maxCodeLen)
        if (completeCodeLen != null) put("completeCodeLen", completeCodeLen)
        put("prefixMatch", prefixMatch)
        if (wildcardChar != null) put("wildcardChar", wildcardChar.toString())
        put("caseFoldAscii", caseFoldAscii)
        put("allowedChars", allowedChars)
        put("maxPrefixCandidates", maxPrefixCandidates)
        put("segmentLattice", segmentLattice)
    }.toString()
}

/** One code-table variant (e.g. Quick 3, Quick 5, Cangjie 3, Cangjie 5, Stroke). */
data class CodeTableVariant(
    val tableId: Int,
    val label: String,
    val assetPath: String,
    val isBuiltInQuick: Boolean = false,
    val meta: CodeTableMetaSpec? = null,
)

data class TableBottomBarSpec(
    val modeSwitchLabel: String = "?123",
    val modeSwitchTarget: String = "number.chinese",
    val commaValue: String = "，",
    val periodValue: String = "。",
    val spaceLabel: String? = null,
    val centerCjkPunctuation: Boolean = false,
)

data class GridKeySpec(
    val id: String,
    val label: String,
    val subLabel: String = "",
    val keyCode: String? = null,
    val kind: KeyboardKeyKind = KeyboardKeyKind.Text,
    val weight: Float = 1f,
    val isModifierStyle: Boolean = false,
    val repeatable: Boolean = kind == KeyboardKeyKind.Delete,
)

/** Declarative layout specification supporting both QWERTY and non-QWERTY (e.g. 9-key Stroke) pads. */
sealed interface KeyboardLayoutSpec {
    val idPrefix: String
    val bottomBar: TableBottomBarSpec

    data class Qwerty(
        override val idPrefix: String,
        val topRow: List<String> = listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
        val middleRow: List<String> = listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
        val bottomRow: List<String> = listOf("z", "x", "c", "v", "b", "n", "m"),
        val keySubLabels: Map<String, String> = emptyMap(),
        val radicalPrimary: Boolean = false,
        override val bottomBar: TableBottomBarSpec = TableBottomBarSpec(),
    ) : KeyboardLayoutSpec

    data class Grid(
        override val idPrefix: String,
        val rows: List<List<GridKeySpec>>,
        override val bottomBar: TableBottomBarSpec = TableBottomBarSpec(),
    ) : KeyboardLayoutSpec
}

/** Complete pluggable definition for a table-driven input method. */
data class TableInputMethodSpec(
    val id: String,
    val subtypeId: Int,
    val shortLabel: String = "速",
    val layout: KeyboardLayoutSpec,
    val variants: List<CodeTableVariant>,
    val defaultTableId: Int,
    val allowedKeys: Set<Char>,
    val caseFoldAscii: Boolean = true,
    val maxSingleCharCodeLength: Int = 2,
    val supportsBilingualEnglish: Boolean = true,
    val supportsSwipe: Boolean = true,
    val spaceBehavior: SpaceKeyBehavior = SpaceKeyBehavior.CommitLiteralWithSpace,
) {
    /** Mixed Chinese/English typing (中英混打) and English swipe require a QWERTY layout. */
    val isBilingualLayoutCompatible: Boolean
        get() = layout is KeyboardLayoutSpec.Qwerty

    val bilingualEnglishEnabled: Boolean
        get() = isBilingualLayoutCompatible && supportsBilingualEnglish

    val swipeSupported: Boolean
        get() = isBilingualLayoutCompatible && supportsSwipe

    fun acceptsKey(char: String): Boolean {
        if (char.length != 1) return false
        val c = if (caseFoldAscii && char[0] in 'A'..'Z') char[0].lowercaseChar() else char[0]
        return c in allowedKeys
    }

    fun supportsTableId(tableId: Int): Boolean = variants.any { it.tableId == tableId }
}

/** Built-in Cangjie/Quick radical labels shared by Quick and future Cangjie layouts. */
val CangjieRadicalLabels: Map<String, String> = mapOf(
    "q" to "手", "w" to "田", "e" to "水", "r" to "口", "t" to "廿",
    "y" to "卜", "u" to "山", "i" to "戈", "o" to "人", "p" to "心",
    "a" to "日", "s" to "尸", "d" to "木", "f" to "火", "g" to "土",
    "h" to "竹", "j" to "十", "k" to "大", "l" to "中",
    "z" to "重", "x" to "難", "c" to "金", "v" to "女", "b" to "月",
    "n" to "弓", "m" to "一",
)

val QuickMethodSpec = TableInputMethodSpec(
    id = KeyboardSettings.LAYOUT_QUICK,
    subtypeId = KeyboardSubtypes.QUICK,
    shortLabel = "速",
    layout = KeyboardLayoutSpec.Qwerty(
        idPrefix = "quick",
        keySubLabels = CangjieRadicalLabels,
    ),
    variants = listOf(
        CodeTableVariant(
            tableId = KeyboardSettings.QUICK_VERSION_3,
            label = "3",
            assetPath = "quick/quick3.bin",
            isBuiltInQuick = true,
        ),
        CodeTableVariant(
            tableId = KeyboardSettings.QUICK_VERSION_5,
            label = "5",
            assetPath = "quick/quick5.bin",
            isBuiltInQuick = true,
        ),
    ),
    defaultTableId = KeyboardSettings.DEFAULT_QUICK_VERSION,
    allowedKeys = ('a'..'z').toSet(),
    caseFoldAscii = true,
    maxSingleCharCodeLength = 2,
    supportsBilingualEnglish = true,
    supportsSwipe = true,
    spaceBehavior = SpaceKeyBehavior.CommitLiteralWithSpace,
)

val CangjieMethodSpec = TableInputMethodSpec(
    id = KeyboardSettings.LAYOUT_CANGJIE,
    subtypeId = KeyboardSubtypes.CANGJIE,
    shortLabel = "倉",
    layout = KeyboardLayoutSpec.Qwerty(
        idPrefix = "cangjie",
        keySubLabels = CangjieRadicalLabels,
        radicalPrimary = true,
        bottomBar = TableBottomBarSpec(spaceLabel = "倉頡", centerCjkPunctuation = true),
    ),
    variants = listOf(
        CodeTableVariant(
            tableId = KeyboardSettings.CANGJIE_TABLE_ID,
            label = "5",
            assetPath = "cangjie/cangjie5.ctbl",
            isBuiltInQuick = false,
            meta = CodeTableMetaSpec(
                maxCodeLen = 5,
                completeCodeLen = null,
                prefixMatch = true,
                wildcardChar = null,
                caseFoldAscii = true,
                allowedChars = "abcdefghijklmnopqrstuvwxyz",
            ),
        ),
    ),
    defaultTableId = KeyboardSettings.CANGJIE_TABLE_ID,
    allowedKeys = ('a'..'z').toSet(),
    caseFoldAscii = true,
    maxSingleCharCodeLength = 5,
    supportsBilingualEnglish = true,
    supportsSwipe = true,
    spaceBehavior = SpaceKeyBehavior.CommitFirstCandidateOrSpace,
)

val StrokeMethodSpec = TableInputMethodSpec(
    id = KeyboardSettings.LAYOUT_STROKE,
    subtypeId = KeyboardSubtypes.STROKE,
    shortLabel = "筆",
    layout = KeyboardLayoutSpec.Grid(
        idPrefix = "stroke",
        rows = listOf(
            listOf(
                GridKeySpec("stroke.row0.0", "一", subLabel = "橫", keyCode = "1"),
                GridKeySpec("stroke.row0.1", "丨", subLabel = "豎", keyCode = "2"),
                GridKeySpec("stroke.row0.2", "丿", subLabel = "撇", keyCode = "3"),
                GridKeySpec(
                    id = "stroke.delete",
                    label = "",
                    kind = KeyboardKeyKind.Delete,
                    isModifierStyle = true,
                    repeatable = true,
                ),
            ),
            listOf(
                GridKeySpec("stroke.row1.0", "丶", subLabel = "點", keyCode = "4"),
                GridKeySpec("stroke.row1.1", "乙", subLabel = "折", keyCode = "5"),
                GridKeySpec("stroke.row1.2", "＊", subLabel = "通配", keyCode = "*"),
                GridKeySpec("stroke.row1.3", "、", keyCode = "、", isModifierStyle = true),
            ),
            listOf(
                GridKeySpec("stroke.row2.0", "！", keyCode = "！", isModifierStyle = true),
                GridKeySpec("stroke.row2.1", "？", keyCode = "？", isModifierStyle = true),
                GridKeySpec("stroke.row2.2", "：", keyCode = "：", isModifierStyle = true),
                GridKeySpec("stroke.row2.3", "；", keyCode = "；", isModifierStyle = true),
            ),
        ),
        bottomBar = TableBottomBarSpec(spaceLabel = "筆畫", centerCjkPunctuation = true),
    ),
    variants = listOf(
        CodeTableVariant(
            tableId = KeyboardSettings.STROKE_TABLE_ID,
            label = "Stroke",
            assetPath = "stroke/stroke.ctbl",
            isBuiltInQuick = false,
            meta = CodeTableMetaSpec(
                maxCodeLen = 32,
                completeCodeLen = null,
                prefixMatch = true,
                wildcardChar = '*',
                caseFoldAscii = false,
                allowedChars = "12345*",
            ),
        ),
    ),
    defaultTableId = KeyboardSettings.STROKE_TABLE_ID,
    allowedKeys = setOf('1', '2', '3', '4', '5', '*'),
    caseFoldAscii = false,
    maxSingleCharCodeLength = 32,
    supportsBilingualEnglish = false,
    supportsSwipe = false,
    spaceBehavior = SpaceKeyBehavior.CommitFirstCandidateOrSpace,
)

val JyutpingMethodSpec = TableInputMethodSpec(
    id = KeyboardSettings.LAYOUT_JYUTPING,
    subtypeId = KeyboardSubtypes.JYUTPING,
    shortLabel = "粵",
    layout = KeyboardLayoutSpec.Qwerty(
        idPrefix = "jyutping",
        keySubLabels = emptyMap(),
        radicalPrimary = false,
        bottomBar = TableBottomBarSpec(spaceLabel = "粵拼", centerCjkPunctuation = true),
    ),
    variants = listOf(
        CodeTableVariant(
            tableId = KeyboardSettings.JYUTPING_TABLE_ID,
            label = "Jyutping",
            assetPath = "jyutping/jyutping.ctbl",
            isBuiltInQuick = false,
            meta = CodeTableMetaSpec(
                maxCodeLen = 6,
                completeCodeLen = null,
                prefixMatch = true,
                wildcardChar = null,
                caseFoldAscii = true,
                allowedChars = "abcdefghijklmnopqrstuvwxyz",
                maxPrefixCandidates = 64,
                segmentLattice = true,
            ),
        ),
    ),
    defaultTableId = KeyboardSettings.JYUTPING_TABLE_ID,
    allowedKeys = ('a'..'z').toSet(),
    caseFoldAscii = true,
    maxSingleCharCodeLength = 6,
    supportsBilingualEnglish = true,
    supportsSwipe = true,
    spaceBehavior = SpaceKeyBehavior.CommitFirstCandidateOrSpace,
)

/**
 * Central registry for table-driven input methods.
 * Adding a new table method (e.g. Cangjie, Stroke, Jyutping) registers its [TableInputMethodSpec]
 * here along with its code-table asset and `res/xml/method.xml` subtype.
 */
object InputMethodRegistry {
    private val methods = linkedMapOf<String, TableInputMethodSpec>(
        QuickMethodSpec.id to QuickMethodSpec,
        CangjieMethodSpec.id to CangjieMethodSpec,
        StrokeMethodSpec.id to StrokeMethodSpec,
        JyutpingMethodSpec.id to JyutpingMethodSpec,
    )

    fun allTableMethods(): List<TableInputMethodSpec> = methods.values.toList()

    fun findById(id: String): TableInputMethodSpec? = methods[id]

    fun findBySubtypeId(subtypeId: Int): TableInputMethodSpec? =
        methods.values.firstOrNull { it.subtypeId == subtypeId }

    fun findByTableId(tableId: Int): TableInputMethodSpec? =
        methods.values.firstOrNull { it.supportsTableId(tableId) }

    fun extraTableVariants(): List<CodeTableVariant> =
        methods.values.flatMap { it.variants }.filterNot { it.isBuiltInQuick }
}
