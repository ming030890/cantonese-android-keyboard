package com.madeinhk.cantonesevoicekeyboard.ui.keyboard

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.madeinhk.cantonesevoicekeyboard.KeyboardSettings
import com.madeinhk.cantonesevoicekeyboard.KeyboardUiState
import com.madeinhk.cantonesevoicekeyboard.hwr.HandwritingCandidate
import com.madeinhk.cantonesevoicekeyboard.theme.CantoneseVoiceKeyboardTheme

@PreviewTest
@Preview(
    name = "Cangjie idle",
    showBackground = true,
    backgroundColor = 0xFF0D1117,
    widthDp = 412,
    heightDp = KeyboardUiDefaults.KeyboardSurfaceHeightDp,
)
@Composable
fun KeyboardScreenCangjieIdleScreenshot() {
    TableMethodScreenshot(
        methodId = KeyboardSettings.LAYOUT_CANGJIE,
        candidates = emptyList(),
    )
}

@PreviewTest
@Preview(
    name = "Cangjie candidates",
    showBackground = true,
    backgroundColor = 0xFF0D1117,
    widthDp = 412,
    heightDp = KeyboardUiDefaults.KeyboardSurfaceHeightDp,
)
@Composable
fun KeyboardScreenCangjieCandidatesScreenshot() {
    TableMethodScreenshot(
        methodId = KeyboardSettings.LAYOUT_CANGJIE,
        candidates = listOf(
            HandwritingCandidate("我", 0),
            HandwritingCandidate("你", 1),
            HandwritingCandidate("好", 2),
            HandwritingCandidate("晶", 3),
            HandwritingCandidate("明", 4),
        ),
    )
}

@PreviewTest
@Preview(
    name = "Stroke idle",
    showBackground = true,
    backgroundColor = 0xFF0D1117,
    widthDp = 412,
    heightDp = KeyboardUiDefaults.KeyboardSurfaceHeightDp,
)
@Composable
fun KeyboardScreenStrokeIdleScreenshot() {
    TableMethodScreenshot(
        methodId = KeyboardSettings.LAYOUT_STROKE,
        candidates = emptyList(),
    )
}

@PreviewTest
@Preview(
    name = "Stroke candidates",
    showBackground = true,
    backgroundColor = 0xFF0D1117,
    widthDp = 412,
    heightDp = KeyboardUiDefaults.KeyboardSurfaceHeightDp,
)
@Composable
fun KeyboardScreenStrokeCandidatesScreenshot() {
    TableMethodScreenshot(
        methodId = KeyboardSettings.LAYOUT_STROKE,
        candidates = listOf(
            HandwritingCandidate("十", 0),
            HandwritingCandidate("干", 1),
            HandwritingCandidate("王", 2),
            HandwritingCandidate("土", 3),
            HandwritingCandidate("三", 4),
        ),
    )
}

@PreviewTest
@Preview(
    name = "Stroke dark",
    showBackground = true,
    backgroundColor = 0xFF0D1117,
    widthDp = 412,
    heightDp = KeyboardUiDefaults.KeyboardSurfaceHeightDp,
)
@Composable
fun KeyboardScreenStrokeDarkScreenshot() {
    TableMethodScreenshot(
        methodId = KeyboardSettings.LAYOUT_STROKE,
        candidates = listOf(
            HandwritingCandidate("一", 0),
            HandwritingCandidate("十", 1),
            HandwritingCandidate("人", 2),
            HandwritingCandidate("大", 3),
        ),
        darkTheme = true,
    )
}

@PreviewTest
@Preview(
    name = "Jyutping idle",
    showBackground = true,
    backgroundColor = 0xFF0D1117,
    widthDp = 412,
    heightDp = KeyboardUiDefaults.KeyboardSurfaceHeightDp,
)
@Composable
fun KeyboardScreenJyutpingIdleScreenshot() {
    TableMethodScreenshot(
        methodId = KeyboardSettings.LAYOUT_JYUTPING,
        candidates = emptyList(),
    )
}

@PreviewTest
@Preview(
    name = "Jyutping candidates",
    showBackground = true,
    backgroundColor = 0xFF0D1117,
    widthDp = 412,
    heightDp = KeyboardUiDefaults.KeyboardSurfaceHeightDp,
)
@Composable
fun KeyboardScreenJyutpingCandidatesScreenshot() {
    TableMethodScreenshot(
        methodId = KeyboardSettings.LAYOUT_JYUTPING,
        candidates = listOf(
            HandwritingCandidate("你好", 0),
            HandwritingCandidate("香港", 1),
            HandwritingCandidate("廣東話", 2),
            HandwritingCandidate("食飯", 3),
        ),
    )
}

@Composable
private fun TableMethodScreenshot(
    methodId: String,
    candidates: List<HandwritingCandidate>,
    darkTheme: Boolean = false,
) {
    CantoneseVoiceKeyboardTheme(darkTheme = darkTheme) {
        KeyboardScreen(
            renderState = KeyboardRenderState(
                voice = KeyboardUiState.Idle,
                inputMode = KeyboardInputMode.Quick,
                activeTableMethodId = methodId,
                quickCandidates = candidates,
                chinesePunctuation = true,
                swipeEnabled = methodId != KeyboardSettings.LAYOUT_STROKE,
            ),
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
