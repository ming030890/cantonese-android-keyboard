package com.madeinhk.cantonesevoicekeyboard.ui.keyboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.madeinhk.cantonesevoicekeyboard.R
import com.madeinhk.cantonesevoicekeyboard.ime.GridKeySpec
import com.madeinhk.cantonesevoicekeyboard.ime.KeyboardLayoutSpec
import com.madeinhk.cantonesevoicekeyboard.ime.QuickMethodSpec
import com.madeinhk.cantonesevoicekeyboard.theme.BrandTheme

private val AlphaRowSpacing = 0.dp

@Composable
fun QuickPanel(
    rowHeight: Dp,
    modifier: Modifier = Modifier,
    keyRegistry: KeyboardKeyRegistry,
    isUppercase: Boolean,
    isCapsLock: Boolean = false,
    standardKeyTouchWidth: Dp,
) {
    TableKeyboardPanel(
        layout = QuickMethodSpec.layout,
        rowHeight = rowHeight,
        modifier = modifier,
        keyRegistry = keyRegistry,
        isUppercase = isUppercase,
        isCapsLock = isCapsLock,
        standardKeyTouchWidth = standardKeyTouchWidth,
    )
}

@Composable
fun TableKeyboardPanel(
    layout: KeyboardLayoutSpec,
    rowHeight: Dp,
    modifier: Modifier = Modifier,
    keyRegistry: KeyboardKeyRegistry,
    isUppercase: Boolean,
    isCapsLock: Boolean = false,
    standardKeyTouchWidth: Dp,
) {
    when (layout) {
        is KeyboardLayoutSpec.Qwerty -> QwertyTablePanel(
            layout = layout,
            rowHeight = rowHeight,
            modifier = modifier,
            keyRegistry = keyRegistry,
            isUppercase = isUppercase,
            isCapsLock = isCapsLock,
            standardKeyTouchWidth = standardKeyTouchWidth,
        )
        is KeyboardLayoutSpec.Grid -> GridTablePanel(
            layout = layout,
            rowHeight = rowHeight,
            modifier = modifier,
            keyRegistry = keyRegistry,
        )
    }
}

@Composable
private fun QwertyTablePanel(
    layout: KeyboardLayoutSpec.Qwerty,
    rowHeight: Dp,
    modifier: Modifier = Modifier,
    keyRegistry: KeyboardKeyRegistry,
    isUppercase: Boolean,
    isCapsLock: Boolean = false,
    standardKeyTouchWidth: Dp,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(AlphaRowSpacing),
    ) {
        QuickKeyRow(
            rowHeight = rowHeight,
            labels = layout.topRow,
            subLabels = layout.keySubLabels,
            radicalPrimary = layout.radicalPrimary,
            uppercase = isUppercase,
            keyRegistry = keyRegistry,
            rowId = "${layout.idPrefix}.row0",
            standardKeyTouchWidth = standardKeyTouchWidth,
        )
        QuickKeyRow(
            rowHeight = rowHeight,
            labels = layout.middleRow,
            subLabels = layout.keySubLabels,
            radicalPrimary = layout.radicalPrimary,
            uppercase = isUppercase,
            leadingWeight = 0.5f,
            trailingWeight = 0.5f,
            keyRegistry = keyRegistry,
            rowId = "${layout.idPrefix}.row1",
            standardKeyTouchWidth = standardKeyTouchWidth,
        )
        QuickBottomLetterRow(
            idPrefix = layout.idPrefix,
            labels = layout.bottomRow,
            subLabels = layout.keySubLabels,
            radicalPrimary = layout.radicalPrimary,
            isUppercase = isUppercase,
            isCapsLock = isCapsLock,
            keyRegistry = keyRegistry,
            rowHeight = rowHeight,
        )
    }
}

@Composable
private fun GridTablePanel(
    layout: KeyboardLayoutSpec.Grid,
    rowHeight: Dp,
    modifier: Modifier = Modifier,
    keyRegistry: KeyboardKeyRegistry,
) {
    val keyboardColors = BrandTheme.colors
    val keyboardTypography = BrandTheme.typography
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(AlphaRowSpacing),
    ) {
        layout.rows.forEachIndexed { rowIndex, keys ->
            val rowId = "${layout.idPrefix}.row$rowIndex"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(rowHeight),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                keys.forEach { spec ->
                    GridTableKey(
                        spec = spec,
                        rowId = rowId,
                        keyRegistry = keyRegistry,
                        modifier = Modifier.weight(spec.weight),
                        backgroundColor = if (spec.isModifierStyle) {
                            keyboardColors.keyboardModifierKeySurface
                        } else {
                            keyboardColors.keyboardKeySurface
                        },
                        textColor = keyboardColors.keyboardKeyOnSurface,
                        textStyle = keyboardTypography.keyboardKey,
                    )
                }
            }
        }
    }
}

@Composable
private fun GridTableKey(
    spec: GridKeySpec,
    rowId: String,
    keyRegistry: KeyboardKeyRegistry,
    modifier: Modifier = Modifier,
    backgroundColor: Color,
    textColor: Color,
    textStyle: androidx.compose.ui.text.TextStyle,
) {
    val key = keyRegistry.key(
        id = spec.id,
        data = KeyData(
            keyId = spec.id,
            kind = spec.kind,
            text = spec.keyCode ?: spec.label.takeIf { spec.kind == KeyboardKeyKind.Text },
            repeatable = spec.repeatable,
            rolloverEligible = spec.kind == KeyboardKeyKind.Text,
        ),
        rowId = rowId,
    )
    KeyVisual(
        key = key,
        keyRegistry = keyRegistry,
        modifier = modifier.fillMaxHeight(),
        backgroundColor = backgroundColor,
    ) {
        if (spec.kind == KeyboardKeyKind.Delete) {
            BackspaceIcon(
                modifier = Modifier.size(22.dp),
                color = textColor,
            )
        } else {
            Box(modifier = Modifier.fillMaxSize()) {
                if (spec.subLabel.isNotEmpty()) {
                    Text(
                        text = spec.subLabel,
                        color = textColor.copy(alpha = 0.5f),
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 4.dp, end = 5.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Text(
                    text = spec.label,
                    color = textColor,
                    style = textStyle.copy(
                        fontSize = if (spec.isModifierStyle) 20.sp else 24.sp,
                        fontWeight = if (spec.isModifierStyle) FontWeight.Normal else FontWeight.Medium,
                        fontFeatureSettings = "palt",
                        textAlign = TextAlign.Center,
                    ),
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
    }
}

@Composable
private fun QuickKeyRow(
    rowHeight: Dp,
    labels: List<String>,
    subLabels: Map<String, String>,
    radicalPrimary: Boolean = false,
    uppercase: Boolean,
    keyRegistry: KeyboardKeyRegistry,
    rowId: String,
    standardKeyTouchWidth: Dp,
    leadingWeight: Float = 0f,
    trailingWeight: Float = 0f,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingWeight > 0f) {
            Spacer(modifier = Modifier.weight(leadingWeight))
        }
        labels.forEachIndexed { index, letter ->
            val commitValue = if (uppercase) letter.uppercase() else letter
            val radical = subLabels[letter].orEmpty()
            val primaryText = if (radicalPrimary && radical.isNotEmpty()) radical else commitValue
            val secondaryText = if (radicalPrimary && radical.isNotEmpty()) commitValue else radical
            QuickCharacterKey(
                key = keyRegistry.key(
                    id = "$rowId.$index",
                    data = KeyData(
                        keyId = "$rowId.$index",
                        kind = KeyboardKeyKind.Text,
                        text = commitValue,
                    ),
                    rowId = rowId,
                ),
                keyRegistry = keyRegistry,
                modifier = Modifier.width(standardKeyTouchWidth),
                label = primaryText,
                radical = secondaryText,
            )
        }
        if (trailingWeight > 0f) {
            Spacer(modifier = Modifier.weight(trailingWeight))
        }
    }
}

@Composable
private fun QuickBottomLetterRow(
    idPrefix: String,
    labels: List<String>,
    subLabels: Map<String, String>,
    radicalPrimary: Boolean = false,
    rowHeight: Dp,
    isUppercase: Boolean,
    isCapsLock: Boolean = false,
    keyRegistry: KeyboardKeyRegistry,
) {
    val keyboardColors = BrandTheme.colors
    val rowId = "$idPrefix.row2"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KeyVisual(
            key = keyRegistry.key(
                id = "$idPrefix.shift",
                data = KeyData(
                    keyId = "$idPrefix.shift",
                    kind = KeyboardKeyKind.Shift,
                    rolloverEligible = false,
                ),
                rowId = rowId,
            ),
            keyRegistry = keyRegistry,
            modifier = Modifier.weight(KeyboardUiDefaults.FunctionKeyWidthFactor),
            backgroundColor = keyboardColors.keyboardModifierKeySurface,
        ) {
            ShiftIcon(
                modifier = Modifier.size(20.dp),
                color = keyboardColors.keyboardKeyOnSurface,
                filled = isUppercase,
                capsLock = isCapsLock,
            )
        }
        labels.forEachIndexed { index, letter ->
            val commitValue = if (isUppercase) letter.uppercase() else letter
            val radical = subLabels[letter].orEmpty()
            val primaryText = if (radicalPrimary && radical.isNotEmpty()) radical else commitValue
            val secondaryText = if (radicalPrimary && radical.isNotEmpty()) commitValue else radical
            QuickCharacterKey(
                key = keyRegistry.key(
                    id = "$rowId.$index",
                    data = KeyData(
                        keyId = "$rowId.$index",
                        kind = KeyboardKeyKind.Text,
                        text = commitValue,
                    ),
                    rowId = rowId,
                ),
                keyRegistry = keyRegistry,
                modifier = Modifier.weight(KeyboardUiDefaults.StandardKeyWidthFactor),
                label = primaryText,
                radical = secondaryText,
            )
        }
        KeyVisual(
            key = keyRegistry.key(
                id = "$idPrefix.delete",
                data = KeyData(
                    keyId = "$idPrefix.delete",
                    kind = KeyboardKeyKind.Delete,
                    repeatable = true,
                    rolloverEligible = false,
                ),
                rowId = rowId,
            ),
            keyRegistry = keyRegistry,
            modifier = Modifier.weight(KeyboardUiDefaults.FunctionKeyWidthFactor),
            backgroundColor = keyboardColors.keyboardModifierKeySurface,
        ) {
            BackspaceIcon(
                modifier = Modifier.size(22.dp),
                color = keyboardColors.keyboardKeyOnSurface,
            )
        }
    }
}

@Composable
private fun QuickCharacterKey(
    key: KeyModel,
    keyRegistry: KeyboardKeyRegistry,
    modifier: Modifier = Modifier,
    label: String,
    radical: String,
    showPressPopup: Boolean = true,
) {
    val keyboardColors = BrandTheme.colors
    val keyboardTypography = BrandTheme.typography
    val isPressed = key.isPressed

    Box(
        modifier = modifier
            .fillMaxHeight()
            .zIndex(if (isPressed) 1f else 0f),
        contentAlignment = Alignment.Center,
    ) {
        KeyVisual(
            key = key,
            keyRegistry = keyRegistry,
            modifier = Modifier.matchParentSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (radical.isNotEmpty()) {
                    Text(
                        text = radical,
                        color = keyboardColors.keyboardKeyOnSurface.copy(alpha = 0.5f),
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 4.dp, end = 5.dp),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Text(
                    text = label,
                    color = keyboardColors.keyboardKeyOnSurface.copy(
                        alpha = if (isPressed) 0.28f else 1f,
                    ),
                    style = keyboardTypography.keyboardKey,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }

        if (isPressed && showPressPopup && label.length == 1) {
            QuickCharacterKeyPopup(
                label = label,
                radical = radical,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-52).dp),
            )
        }
    }
}

@Composable
private fun QuickCharacterKeyPopup(
    label: String,
    radical: String,
    modifier: Modifier = Modifier,
) {
    val keyboardColors = BrandTheme.colors
    val popupShape = RoundedCornerShape(32.dp)
    Box(
        modifier = modifier
            .size(width = 60.dp, height = 64.dp)
            .shadow(
                elevation = 8.dp,
                shape = popupShape,
                ambientColor = Color.Black.copy(alpha = 0.18f),
                spotColor = Color.Black.copy(alpha = 0.22f),
            )
            .clip(popupShape)
            .background(keyboardColors.keyboardKeySurface)
            .border(1.dp, Color.Black.copy(alpha = 0.04f), popupShape),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (radical.isNotEmpty()) {
                Text(
                    text = radical,
                    color = keyboardColors.keyboardKeyOnSurface.copy(alpha = 0.6f),
                    fontSize = 11.sp,
                    lineHeight = 12.sp,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Text(
                text = label,
                color = keyboardColors.keyboardKeyOnSurface,
                fontSize = 30.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.Normal,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun QuickBottomRow(
    rowHeight: Dp,
    action: KeyboardAction,
    keyRegistry: KeyboardKeyRegistry,
    modeSwitchLabel: String = "?123",
    modeSwitchTarget: String = "number.chinese",
    commaValue: String = "，",
    periodValue: String = "。",
    spaceLabel: String? = null,
    centerCjkPunctuation: Boolean = false,
) {
    val keyboardColors = BrandTheme.colors
    val keyboardTypography = BrandTheme.typography
    val primaryColor = MaterialTheme.colorScheme.primary
    val punctuationStyle = if (centerCjkPunctuation) {
        keyboardTypography.keyboardUtilityKey.copy(fontFeatureSettings = "palt", textAlign = TextAlign.Center)
    } else {
        keyboardTypography.keyboardUtilityKey
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KeyVisual(
            key = keyRegistry.key(
                id = "quick.bottom.mode",
                data = KeyData(
                    keyId = "quick.bottom.mode",
                    kind = KeyboardKeyKind.ModeSwitch,
                    text = modeSwitchTarget,
                ),
                rowId = "quick.bottom",
            ),
            keyRegistry = keyRegistry,
            modifier = Modifier.weight(1.3f),
            backgroundColor = keyboardColors.keyboardModifierKeySurface,
            shape = CircleShape,
        ) {
            ModeKeyLabel(modeSwitchLabel)
        }

        KeyVisual(
            key = keyRegistry.key(
                id = "quick.bottom.comma",
                data = KeyData(
                    "quick.bottom.comma",
                    KeyboardKeyKind.Text,
                    text = commaValue,
                ),
                rowId = "quick.bottom",
            ),
            keyRegistry = keyRegistry,
            modifier = Modifier.weight(0.9f),
            backgroundColor = keyboardColors.keyboardModifierKeySurface,
        ) {
            BottomPunctuationLabel(
                text = commaValue,
                color = keyboardColors.keyboardKeyOnSurface,
                style = punctuationStyle,
            )
        }

        KeyVisual(
            key = keyRegistry.key(
                id = "quick.bottom.emoji",
                data = KeyData("quick.bottom.emoji", KeyboardKeyKind.Emoji),
                rowId = "quick.bottom",
            ),
            keyRegistry = keyRegistry,
            modifier = Modifier.weight(0.9f),
        ) {
            SmileIcon(
                modifier = Modifier.size(22.dp),
                color = keyboardColors.keyboardKeyOnSurface,
            )
        }

        KeyVisual(
            key = keyRegistry.key(
                id = "quick.bottom.space",
                data = KeyData("quick.bottom.space", KeyboardKeyKind.Space),
                rowId = "quick.bottom",
            ),
            keyRegistry = keyRegistry,
            modifier = Modifier.weight(4.6f),
        ) {
            Text(
                text = spaceLabel ?: stringResource(R.string.keyboard_key_space),
                color = keyboardColors.keyboardKeyOnSurface,
                style = keyboardTypography.keyboardSpaceKey,
            )
        }

        KeyVisual(
            key = keyRegistry.key(
                id = "quick.bottom.period",
                data = KeyData("quick.bottom.period", KeyboardKeyKind.Text, text = periodValue),
                rowId = "quick.bottom",
            ),
            keyRegistry = keyRegistry,
            modifier = Modifier.weight(0.9f),
            backgroundColor = keyboardColors.keyboardModifierKeySurface,
        ) {
            BottomPunctuationLabel(
                text = periodValue,
                color = keyboardColors.keyboardKeyOnSurface,
                style = punctuationStyle,
            )
        }

        KeyVisual(
            key = keyRegistry.key(
                id = "quick.bottom.enter",
                data = KeyData("quick.bottom.enter", KeyboardKeyKind.Enter),
                rowId = "quick.bottom",
            ),
            keyRegistry = keyRegistry,
            modifier = Modifier.weight(1.25f),
            backgroundColor = primaryColor,
            shape = CircleShape,
        ) {
            KeyboardActionIcon(
                action = action,
                modifier = Modifier.size(22.dp),
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
    }
}
