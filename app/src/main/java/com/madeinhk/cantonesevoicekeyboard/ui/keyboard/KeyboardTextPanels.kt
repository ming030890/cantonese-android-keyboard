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
import com.madeinhk.cantonesevoicekeyboard.theme.BrandTheme

private val AlphaRowSpacing = 0.dp

internal enum class SymbolVariant {
    Chinese,
    English,
}

@Composable
internal fun NumberPanel(
    rowHeight: Dp,
    modifier: Modifier = Modifier,
    variant: SymbolVariant,
    keyRegistry: KeyboardKeyRegistry,
    showMoreSymbols: Boolean,
    standardKeyTouchWidth: Dp,
) {
    val rows = if (showMoreSymbols) {
        listOf(
            listOf("[", "]", "{", "}", "#", "%", "^", "*", "+", "="),
            listOf("_", "\\", "|", "~", "<", ">", "$", "€", "£", "¥"),
            listOf(".", ",", "?", "!", "'", "\"", ":", ";"),
        )
    } else {
        listOf(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
            listOf("@", "#", "£", "_", "&", "-", "+", "(", ")", "/"),
            listOf("*", "\"", "'", ":", ";", "!", "?"),
        )
    }

    SymbolGridPanel(
        rowHeight = rowHeight,
        modifier = modifier,
        rows = rows,
        variant = variant,
        showMoreSymbols = showMoreSymbols,
        keyRegistry = keyRegistry,
        standardKeyTouchWidth = standardKeyTouchWidth,
    )
}

@Composable
internal fun NumPadPanel(
    rowHeight: Dp,
    action: KeyboardAction,
    keyRegistry: KeyboardKeyRegistry,
    variant: NumPadVariant = NumPadVariant.Number,
    modifier: Modifier = Modifier,
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val keyboardColors = BrandTheme.colors
    val keyboardTypography = BrandTheme.typography
    val (bottomLeftKey, bottomRightKey) = when (variant) {
        NumPadVariant.Number -> "," to "."
        NumPadVariant.Phone -> "+" to "#"
        NumPadVariant.DateTime -> "/" to ":"
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(AlphaRowSpacing),
    ) {
        NumPadDigitRow(
            rowHeight = rowHeight,
            digits = listOf("1", "2", "3"),
            rowId = "numpad.row0",
            keyRegistry = keyRegistry,
        ) {
            KeyVisual(
                key = keyRegistry.key(
                    id = "numpad.row0.minus",
                    data = KeyData("numpad.row0.minus", KeyboardKeyKind.Text, text = "-"),
                    rowId = "numpad.row0",
                ),
                keyRegistry = keyRegistry,
                modifier = Modifier.weight(KeyboardUiDefaults.FunctionKeyWidthFactor),
                backgroundColor = keyboardColors.keyboardModifierKeySurface,
            ) {
                Text(
                    text = "-",
                    color = keyboardColors.keyboardKeyOnSurface,
                    style = keyboardTypography.keyboardUtilityKey,
                )
            }
        }
        NumPadDigitRow(
            rowHeight = rowHeight,
            digits = listOf("4", "5", "6"),
            rowId = "numpad.row1",
            keyRegistry = keyRegistry,
        ) {
            KeyVisual(
                key = keyRegistry.key(
                    id = "numpad.row1.space",
                    data = KeyData("numpad.row1.space", KeyboardKeyKind.Space),
                    rowId = "numpad.row1",
                ),
                keyRegistry = keyRegistry,
                modifier = Modifier.weight(KeyboardUiDefaults.FunctionKeyWidthFactor),
                backgroundColor = keyboardColors.keyboardModifierKeySurface,
                accessibilityDescription = stringResource(R.string.keyboard_key_space),
            ) {
                SpaceBarIcon(
                    modifier = Modifier.size(22.dp),
                    color = keyboardColors.keyboardKeyOnSurface,
                )
            }
        }
        NumPadDigitRow(
            rowHeight = rowHeight,
            digits = listOf("7", "8", "9"),
            rowId = "numpad.row2",
            keyRegistry = keyRegistry,
        ) {
            KeyVisual(
                key = keyRegistry.key(
                    id = "numpad.row2.delete",
                    data = KeyData("numpad.row2.delete", KeyboardKeyKind.Delete),
                    rowId = "numpad.row2",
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowHeight),
            horizontalArrangement = Arrangement.spacedBy(KeyboardUiDefaults.BottomRowKeySpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KeyVisual(
                key = keyRegistry.key(
                    id = "numpad.row3.left",
                    data = KeyData("numpad.row3.left", KeyboardKeyKind.Text, text = bottomLeftKey),
                    rowId = "numpad.row3",
                ),
                keyRegistry = keyRegistry,
                modifier = Modifier.weight(KeyboardUiDefaults.PhoneKeyWidthFactor),
                backgroundColor = keyboardColors.keyboardModifierKeySurface,
            ) {
                Text(
                    text = bottomLeftKey,
                    color = keyboardColors.keyboardKeyOnSurface,
                    style = keyboardTypography.keyboardUtilityKey,
                )
            }
            CharacterKey(
                key = keyRegistry.key(
                    id = "numpad.row3.0",
                    data = KeyData("numpad.row3.0", KeyboardKeyKind.Text, text = "0"),
                    rowId = "numpad.row3",
                ),
                keyRegistry = keyRegistry,
                modifier = Modifier.weight(KeyboardUiDefaults.PhoneKeyWidthFactor),
                label = "0",
                showPressPopup = false,
            )
            KeyVisual(
                key = keyRegistry.key(
                    id = "numpad.row3.right",
                    data = KeyData("numpad.row3.right", KeyboardKeyKind.Text, text = bottomRightKey),
                    rowId = "numpad.row3",
                ),
                keyRegistry = keyRegistry,
                modifier = Modifier.weight(KeyboardUiDefaults.PhoneKeyWidthFactor),
                backgroundColor = keyboardColors.keyboardModifierKeySurface,
            ) {
                Text(
                    text = bottomRightKey,
                    color = keyboardColors.keyboardKeyOnSurface,
                    style = keyboardTypography.keyboardUtilityKey,
                )
            }
            KeyVisual(
                key = keyRegistry.key(
                    id = "numpad.row3.enter",
                    data = KeyData("numpad.row3.enter", KeyboardKeyKind.Enter),
                    rowId = "numpad.row3",
                ),
                keyRegistry = keyRegistry,
                modifier = Modifier.weight(KeyboardUiDefaults.FunctionKeyWidthFactor),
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
}

@Composable
private fun NumPadDigitRow(
    rowHeight: Dp,
    digits: List<String>,
    rowId: String,
    keyRegistry: KeyboardKeyRegistry,
    trailingFunctionKey: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight),
        horizontalArrangement = Arrangement.spacedBy(KeyboardUiDefaults.BottomRowKeySpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        digits.forEach { digit ->
            CharacterKey(
                key = keyRegistry.key(
                    id = "$rowId.$digit",
                    data = KeyData("$rowId.$digit", KeyboardKeyKind.Text, text = digit),
                    rowId = rowId,
                ),
                keyRegistry = keyRegistry,
                modifier = Modifier.weight(KeyboardUiDefaults.PhoneKeyWidthFactor),
                label = digit,
                showPressPopup = false,
            )
        }
        trailingFunctionKey()
    }
}

@Composable
fun AlphaNumPanel(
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
        KeyRow(
            rowHeight = rowHeight,
            labels = listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
            uppercase = isUppercase,
            keyRegistry = keyRegistry,
            rowId = "alpha.row0",
            standardKeyTouchWidth = standardKeyTouchWidth,
        )
        KeyRow(
            rowHeight = rowHeight,
            labels = listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
            uppercase = isUppercase,
            leadingWeight = 0.5f,
            trailingWeight = 0.5f,
            keyRegistry = keyRegistry,
            rowId = "alpha.row1",
            standardKeyTouchWidth = standardKeyTouchWidth,
        )
        BottomLetterRow(
            isUppercase = isUppercase,
            isCapsLock = isCapsLock,
            keyRegistry = keyRegistry,
            rowHeight = rowHeight
        )
    }
}

@Composable
private fun BottomLetterRow(
    rowHeight: Dp,
    isUppercase: Boolean,
    isCapsLock: Boolean = false,
    keyRegistry: KeyboardKeyRegistry,
) {
    val keyboardColors = BrandTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KeyVisual(
            key = keyRegistry.key(
                id = "alpha.shift",
                data = KeyData("alpha.shift", KeyboardKeyKind.Shift),
                rowId = "alpha.row2",
            ),
            keyRegistry = keyRegistry,
            modifier = Modifier.weight(KeyboardUiDefaults.FunctionKeyWidthFactor),
            backgroundColor = keyboardColors.keyboardModifierKeySurface,
        ) {
            ShiftIcon(
                modifier = Modifier.size(21.dp),
                color = keyboardColors.keyboardKeyOnSurface,
                filled = isUppercase,
                capsLock = isCapsLock,
            )
        }
        listOf("z", "x", "c", "v", "b", "n", "m").forEach { key ->
            val label = if (isUppercase) key.uppercase() else key
            CharacterKey(
                key = keyRegistry.key(
                    id = "alpha.row2.$key",
                    data = KeyData(
                        keyId = "alpha.row2.$key",
                        kind = KeyboardKeyKind.Text,
                        text = label,
                        popupLabel = label,
                    ),
                    rowId = "alpha.row2",
                ),
                keyRegistry = keyRegistry,
                modifier = Modifier.weight(KeyboardUiDefaults.StandardKeyWidthFactor),
                label = label,
            )
        }
        KeyVisual(
            key = keyRegistry.key(
                id = "alpha.delete",
                data = KeyData("alpha.delete", KeyboardKeyKind.Delete),
                rowId = "alpha.row2",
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
private fun SymbolGridPanel(
    rowHeight: Dp,
    modifier: Modifier = Modifier,
    rows: List<List<String>>,
    variant: SymbolVariant,
    showMoreSymbols: Boolean,
    keyRegistry: KeyboardKeyRegistry,
    standardKeyTouchWidth: Dp,
) {
    val keyboardColors = BrandTheme.colors
    val keyboardTypography = BrandTheme.typography
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(AlphaRowSpacing),
    ) {
        rows.forEachIndexed { index, row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(rowHeight),
                horizontalArrangement = if (index == 2) {
                    Arrangement.spacedBy(5.dp)
                } else {
                    Arrangement.Start
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (index == 2) {
                    KeyVisual(
                        key = keyRegistry.key(
                            id = "number.row$index.more",
                            data = KeyData(
                                "number.row$index.more",
                                KeyboardKeyKind.SymbolMore,
                            ),
                            rowId = "number.row$index",
                        ),
                        keyRegistry = keyRegistry,
                        modifier = Modifier.weight(KeyboardUiDefaults.FunctionKeyWidthFactor),
                        backgroundColor = keyboardColors.keyboardModifierKeySurface,
                    ) {
                        Text(
                            text = if (showMoreSymbols) "123" else "=<",
                            color = keyboardColors.keyboardKeyOnSurface,
                            style = keyboardTypography.keyboardModeSwitchKey,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                row.forEachIndexed { keyIndex, key ->
                    val commitValue = key.toSymbolCommitValue(variant)
                    CharacterKey(
                        key = keyRegistry.key(
                            id = "number.row$index.$keyIndex",
                            data = KeyData(
                                keyId = "number.row$index.$keyIndex",
                                kind = KeyboardKeyKind.Text,
                                text = commitValue,
                            ),
                            rowId = "number.row$index",
                        ),
                        keyRegistry = keyRegistry,
                        modifier = if (index == 2) {
                            Modifier.weight(KeyboardUiDefaults.StandardKeyWidthFactor)
                        } else {
                            Modifier.width(standardKeyTouchWidth)
                        },
                        label = commitValue,
                        showPressPopup = false,
                    )
                }

                if (index == 2) {
                    KeyVisual(
                        key = keyRegistry.key(
                            id = "number.row$index.delete",
                            data = KeyData(
                                "number.row$index.delete",
                                KeyboardKeyKind.Delete,
                            ),
                            rowId = "number.row$index",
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
        }
    }
}

internal fun String.toSymbolCommitValue(variant: SymbolVariant): String {
    if (variant != SymbolVariant.Chinese) return this
    return when (this) {
        "," -> "，"
        "." -> "。"
        "?" -> "？"
        "!" -> "！"
        ":" -> "："
        ";" -> "；"
        "(" -> "（"
        ")" -> "）"
        "[" -> "【"
        "]" -> "】"
        "{" -> "「"
        "}" -> "」"
        "<" -> "《"
        ">" -> "》"
        "\"" -> "“"
        "'" -> "‘"
        "-" -> "－"
        "_" -> "＿"
        "/" -> "／"
        "\\" -> "＼"
        else -> this
    }
}

@Composable
private fun KeyRow(
    rowHeight: Dp,
    labels: List<String>,
    uppercase: Boolean = false,
    leadingWeight: Float = 0f,
    trailingWeight: Float = 0f,
    showPressPopup: Boolean = true,
    keyRegistry: KeyboardKeyRegistry,
    rowId: String,
    standardKeyTouchWidth: Dp,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingWeight > 0f) {
            Spacer(modifier = Modifier.width(standardKeyTouchWidth * leadingWeight))
        }
        labels.forEach { key ->
            val label = if (uppercase) key.uppercase() else key
            CharacterKey(
                key = keyRegistry.key(
                    id = "$rowId.$key",
                    data = KeyData(
                        keyId = "$rowId.$key",
                        kind = KeyboardKeyKind.Text,
                        text = label,
                        popupLabel = label,
                    ),
                    rowId = rowId,
                ),
                keyRegistry = keyRegistry,
                modifier = Modifier.width(standardKeyTouchWidth),
                label = label,
                showPressPopup = showPressPopup,
            )
        }
        if (trailingWeight > 0f) {
            Spacer(modifier = Modifier.width(standardKeyTouchWidth * trailingWeight))
        }
    }
}

@Composable
internal fun AlphaNumBottomRow(
    rowHeight: Dp,
    action: KeyboardAction,
    keyRegistry: KeyboardKeyRegistry,
    modeSwitchLabel: String,
    modeSwitchTarget: String,
    commaValue: String,
    periodValue: String,
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val keyboardColors = BrandTheme.colors
    val keyboardTypography = BrandTheme.typography
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight),
        horizontalArrangement = Arrangement.spacedBy(KeyboardUiDefaults.BottomRowKeySpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KeyVisual(
            key = keyRegistry.key(
                id = "text.bottom.mode",
                data = KeyData(
                    "text.bottom.mode",
                    KeyboardKeyKind.ModeSwitch,
                    text = modeSwitchTarget,
                ),
                rowId = "text.bottom",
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
                id = "text.bottom.comma",
                data = KeyData(
                    "text.bottom.comma",
                    KeyboardKeyKind.Text,
                    text = commaValue,
                ),
                rowId = "text.bottom",
            ),
            keyRegistry = keyRegistry,
            modifier = Modifier.weight(0.9f),
            backgroundColor = keyboardColors.keyboardModifierKeySurface,
        ) {
            BottomPunctuationLabel(
                text = commaValue,
                color = keyboardColors.keyboardKeyOnSurface,
                style = keyboardTypography.keyboardUtilityKey,
            )
        }
        KeyVisual(
            key = keyRegistry.key(
                id = "text.bottom.emoji",
                data = KeyData("text.bottom.emoji", KeyboardKeyKind.Emoji),
                rowId = "text.bottom",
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
                id = "text.bottom.space",
                data = KeyData("text.bottom.space", KeyboardKeyKind.Space),
                rowId = "text.bottom",
            ),
            keyRegistry = keyRegistry,
            modifier = Modifier.weight(4.6f),
        ) {
            Text(
                text = stringResource(R.string.keyboard_key_space),
                color = keyboardColors.keyboardKeyOnSurface,
                style = keyboardTypography.keyboardSpaceKey,
            )
        }
        KeyVisual(
            key = keyRegistry.key(
                id = "text.bottom.period",
                data = KeyData("text.bottom.period", KeyboardKeyKind.Text, text = periodValue),
                rowId = "text.bottom",
            ),
            keyRegistry = keyRegistry,
            modifier = Modifier.weight(0.9f),
            backgroundColor = keyboardColors.keyboardModifierKeySurface,
        ) {
            BottomPunctuationLabel(
                text = periodValue,
                color = keyboardColors.keyboardKeyOnSurface,
                style = keyboardTypography.keyboardUtilityKey,
            )
        }
        KeyVisual(
            key = keyRegistry.key(
                id = "text.bottom.enter",
                data = KeyData("text.bottom.enter", KeyboardKeyKind.Enter),
                rowId = "text.bottom",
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

@Composable
private fun CharacterKey(
    key: KeyModel,
    keyRegistry: KeyboardKeyRegistry,
    modifier: Modifier = Modifier,
    label: String,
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
            Text(
                text = label,
                color = keyboardColors.keyboardKeyOnSurface.copy(
                    alpha = if (isPressed) 0.28f else 1f,
                ),
                style = keyboardTypography.keyboardKey,
            )
        }

        if (isPressed && showPressPopup && label.length == 1) {
            CharacterKeyPopup(
                label = label,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-52).dp),
            )
        }
    }
}

@Composable
private fun CharacterKeyPopup(
    label: String,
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
        Text(
            text = label,
            color = keyboardColors.keyboardKeyOnSurface,
            fontSize = 34.sp,
            lineHeight = 36.sp,
            fontWeight = FontWeight.Normal,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun BottomPunctuationLabel(
    text: String,
    color: Color,
    style: androidx.compose.ui.text.TextStyle,
) {
    val opticalModifier = when (text) {
        "，" -> Modifier.offset(x = 3.dp, y = (-4).dp)
        "。" -> Modifier.offset(x = 0.dp, y = (-5).dp)
        else -> Modifier
    }
    Text(
        text = text,
        color = color,
        style = style.copy(
            fontFeatureSettings = "palt",
            textAlign = TextAlign.Center,
        ),
        modifier = opticalModifier,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
internal fun ModeKeyLabel(label: String) {
    Text(
        text = label,
        color = BrandTheme.colors.keyboardKeyOnSurface,
        style = BrandTheme.typography.keyboardModeSwitchKey,
        maxLines = 1,
        softWrap = false,
    )
}
