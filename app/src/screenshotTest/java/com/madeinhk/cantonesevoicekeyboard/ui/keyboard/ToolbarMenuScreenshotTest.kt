package com.madeinhk.cantonesevoicekeyboard.ui.keyboard

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.madeinhk.cantonesevoicekeyboard.KeyboardSettings
import com.madeinhk.cantonesevoicekeyboard.KeyboardUiState
import com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate
import com.madeinhk.cantonesevoicekeyboard.theme.CantoneseVoiceKeyboardTheme
import com.madeinhk.cantonesevoicekeyboard.theme.KeyboardThemeId

@PreviewTest
@Preview(
    name = "Toolbar menu expanded traditional light",
    showBackground = true,
    backgroundColor = 0xFF0D1117,
    widthDp = 412,
    heightDp = KeyboardUiDefaults.KeyboardSurfaceHeightDp,
)
@Composable
fun KeyboardToolbarMenuTraditionalLightScreenshot() {
    ToolbarMenuPreview(
        toolbarMenuOpen = true,
        simplifiedOutput = false,
        darkTheme = false,
    )
}

@PreviewTest
@Preview(
    name = "Toolbar menu expanded simplified light",
    showBackground = true,
    backgroundColor = 0xFF0D1117,
    widthDp = 412,
    heightDp = KeyboardUiDefaults.KeyboardSurfaceHeightDp,
)
@Composable
fun KeyboardToolbarMenuSimplifiedLightScreenshot() {
    ToolbarMenuPreview(
        toolbarMenuOpen = true,
        simplifiedOutput = true,
        darkTheme = false,
    )
}

@PreviewTest
@Preview(
    name = "Toolbar menu expanded simplified dark",
    showBackground = true,
    backgroundColor = 0xFF0D1117,
    widthDp = 412,
    heightDp = KeyboardUiDefaults.KeyboardSurfaceHeightDp,
)
@Composable
fun KeyboardToolbarMenuSimplifiedDarkScreenshot() {
    ToolbarMenuPreview(
        toolbarMenuOpen = true,
        simplifiedOutput = true,
        darkTheme = true,
    )
}

@PreviewTest
@Preview(
    name = "Toolbar collapsed simplified candidates",
    showBackground = true,
    backgroundColor = 0xFF0D1117,
    widthDp = 412,
    heightDp = KeyboardUiDefaults.KeyboardSurfaceHeightDp,
)
@Composable
fun KeyboardToolbarCollapsedSimplifiedCandidatesScreenshot() {
    ToolbarMenuPreview(
        toolbarMenuOpen = false,
        simplifiedOutput = true,
        darkTheme = false,
        candidates = listOf(
            HandwritingCandidate("广东话", 0),
            HandwritingCandidate("香港", 1),
            HandwritingCandidate("简体", 2),
            HandwritingCandidate("输入法", 3),
        ),
    )
}

@PreviewTest
@Preview(
    name = "Material You light candidates",
    showBackground = true,
    backgroundColor = 0xFF0D1117,
    widthDp = 412,
    heightDp = KeyboardUiDefaults.KeyboardSurfaceHeightDp,
)
@Composable
fun KeyboardMaterialYouLightScreenshot() {
    val sampleDynamicLight = lightColorScheme(
        primary = Color(0xFF3E5AA9),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFDBE1FF),
        secondaryContainer = Color(0xFFDCE1F4),
        surface = Color(0xFFFAF8FF),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF3F3FA),
        surfaceContainer = Color(0xFFEDEDF4),
        onSurface = Color(0xFF1A1B21),
        onSurfaceVariant = Color(0xFF45464F),
    )
    ToolbarMenuPreview(
        toolbarMenuOpen = false,
        simplifiedOutput = false,
        darkTheme = false,
        themeId = KeyboardThemeId.MaterialYou,
        colorSchemeOverride = sampleDynamicLight,
        candidates = listOf(
            HandwritingCandidate("你好", 0),
            HandwritingCandidate("香港", 1),
            HandwritingCandidate("廣東話", 2),
            HandwritingCandidate("食飯", 3),
        ),
    )
}

@PreviewTest
@Preview(
    name = "Material You dark menu",
    showBackground = true,
    backgroundColor = 0xFF0D1117,
    widthDp = 412,
    heightDp = KeyboardUiDefaults.KeyboardSurfaceHeightDp,
)
@Composable
fun KeyboardMaterialYouDarkMenuScreenshot() {
    val sampleDynamicDark = darkColorScheme(
        primary = Color(0xFFB4C5FF),
        onPrimary = Color(0xFF002A78),
        primaryContainer = Color(0xFF244290),
        secondaryContainer = Color(0xFF3E4559),
        surface = Color(0xFF121318),
        surfaceContainerLowest = Color(0xFF0D0E13),
        surfaceContainerLow = Color(0xFF1A1B21),
        surfaceContainerHigh = Color(0xFF2B2C33),
        onSurface = Color(0xFFE3E2E9),
        onSurfaceVariant = Color(0xFFC5C6D0),
    )
    ToolbarMenuPreview(
        toolbarMenuOpen = true,
        simplifiedOutput = true,
        darkTheme = true,
        themeId = KeyboardThemeId.MaterialYou,
        colorSchemeOverride = sampleDynamicDark,
    )
}

@Composable
private fun ToolbarMenuPreview(
    toolbarMenuOpen: Boolean,
    simplifiedOutput: Boolean,
    darkTheme: Boolean,
    candidates: List<HandwritingCandidate> = emptyList(),
    themeId: KeyboardThemeId = KeyboardThemeId.TurtleDefault,
    colorSchemeOverride: ColorScheme? = null,
) {
    CantoneseVoiceKeyboardTheme(
        darkTheme = darkTheme,
        themeId = themeId,
        colorSchemeOverride = colorSchemeOverride,
    ) {
        KeyboardScreen(
            renderState = KeyboardRenderState(
                voice = KeyboardUiState.Idle,
                inputMode = KeyboardInputMode.Quick,
                activeTableMethodId = KeyboardSettings.LAYOUT_QUICK,
                quickCandidates = candidates,
                chinesePunctuation = true,
                simplifiedOutput = simplifiedOutput,
            ),
            initialToolbarMenuOpen = toolbarMenuOpen,
            onToggleRecording = {},
            onDeleteSurroundingText = {},
            onCommitText = {},
            onSendSpace = {},
            onSendEnter = {},
            onOpenSettings = {},
            onPasteClipboard = {},
            onHandwritingChanged = { _, _, _, _, _, _ -> },
            onHandwritingCandidateSelected = {},
            onEmojiPicked = {},
        )
    }
}
