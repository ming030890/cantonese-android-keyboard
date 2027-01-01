package com.madeinhk.cantonesevoicekeyboard.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle

/**
 * Brand design values that aren't part of Material's standard [androidx.compose.material3.ColorScheme]
 * (e.g. the screen's gradient backdrop). Decided once in [CantoneseVoiceKeyboardTheme]
 * alongside the color scheme and read via [BrandTheme.colors], so screens never
 * have to infer light/dark themselves.
 */
@Immutable
data class BrandColors(
    val backgroundGradient: Brush,
    val keyboardBackground: Brush,
    val keyboardKeySurface: Color,
    val keyboardModifierKeySurface: Color,
    val keyboardKeyOnSurface: Color,
    val voiceActive: Color,
    val voiceActiveContainer: Color,
    val voiceActivePulse: Color,
    val voiceOnActive: Color,
)

@Immutable
data class BrandTypography(
    val keyboardKey: TextStyle,
    val keyboardUtilityKey: TextStyle,
    val keyboardHint: TextStyle,
    val keyboardSpaceKey: TextStyle,
    val keyboardModeSwitchKey: TextStyle
)

private val DefaultBrandTypography = BrandTypography(
    keyboardKey = KeyboardKeyTextStyle,
    keyboardUtilityKey = KeyboardUtilityKeyTextStyle,
    keyboardHint = KeyboardHintTextStyle,
    keyboardSpaceKey = KeyboardSpaceKeyTextStyle,
    keyboardModeSwitchKey = KeyboardModeSwitchKeyTextStyle
)

private val DarkBrandColors = BrandColors(
    backgroundGradient = Brush.verticalGradient(listOf(DarkMidnight, CarbonBlack)),
    keyboardBackground = Brush.verticalGradient(listOf(CardGray, DarkMidnight)),
    keyboardKeySurface = DarkKeyboardKeySurface,
    keyboardModifierKeySurface = DarkKeyboardModifierKeySurface,
    keyboardKeyOnSurface = Color.White,
    voiceActive = NeonCyan,
    voiceActiveContainer = DarkVoiceActiveContainer,
    voiceActivePulse = DarkVoiceActivePulse,
    voiceOnActive = CarbonBlack,
)

private val LightBrandColors = BrandColors(
    backgroundGradient = Brush.verticalGradient(listOf(LightGradientTop, LightGradientBottom)),
    keyboardBackground = Brush.verticalGradient(
        listOf(KeyboardBackgroundTop, KeyboardBackgroundBottom)
    ),
    keyboardKeySurface = KeyboardKeySurface,
    keyboardModifierKeySurface = KeyboardModifierKeySurface,
    keyboardKeyOnSurface = KeyboardKeyOnSurface,
    voiceActive = LightPrimaryTeal,
    voiceActiveContainer = LightVoiceActiveContainer,
    voiceActivePulse = LightVoiceActivePulse,
    voiceOnActive = LightSurface,
)

private val LocalBrandColors = staticCompositionLocalOf { DarkBrandColors }
private val LocalBrandTypography = staticCompositionLocalOf { DefaultBrandTypography }

/** Accessor for brand design values provided by [CantoneseVoiceKeyboardTheme]. */
object BrandTheme {
    val colors: BrandColors
        @Composable
        @ReadOnlyComposable
        get() = LocalBrandColors.current

    val typography: BrandTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalBrandTypography.current
}

private val DarkColorScheme = darkColorScheme(
    primary = NeonCyan,
    background = DarkMidnight,
    surface = CardGray,
    outline = BorderGray,
    error = ClearRed,
    onPrimary = CarbonBlack,
    onBackground = Color.White,
    onSurface = Color.White,
    onSurfaceVariant = TextGray
)

private val LightColorScheme =
  lightColorScheme(
    primary = LightPrimaryTeal,
    background = LightBackground,
    surface = LightSurface,
    outline = LightBorder,
    error = ClearRed,
    onPrimary = Color.White,
    onBackground = LightOnSurface,
    onSurface = LightOnSurface,
    onSurfaceVariant = LightTextGray
  )

enum class KeyboardThemeId(val id: String) {
    MaterialYou("material_you"),
    TurtleDefault("turtle_default"),
    ;

    companion object {
        fun fromId(id: String?): KeyboardThemeId =
            entries.firstOrNull { it.id == id } ?: TurtleDefault
    }
}

private fun materialYouBrandColors(colorScheme: ColorScheme, darkTheme: Boolean): BrandColors =
    if (darkTheme) {
        BrandColors(
            backgroundGradient = Brush.verticalGradient(
                listOf(colorScheme.surfaceContainerLowest, colorScheme.surface),
            ),
            keyboardBackground = Brush.verticalGradient(
                listOf(colorScheme.surfaceContainerLow, colorScheme.surfaceContainerLowest),
            ),
            keyboardKeySurface = colorScheme.surfaceContainerHigh,
            keyboardModifierKeySurface = colorScheme.secondaryContainer,
            keyboardKeyOnSurface = colorScheme.onSurface,
            voiceActive = colorScheme.primary,
            voiceActiveContainer = colorScheme.primaryContainer,
            voiceActivePulse = colorScheme.primary.copy(alpha = 0.24f),
            voiceOnActive = colorScheme.onPrimary,
        )
    } else {
        BrandColors(
            backgroundGradient = Brush.verticalGradient(
                listOf(colorScheme.surface, colorScheme.surfaceContainerLow),
            ),
            keyboardBackground = Brush.verticalGradient(
                listOf(colorScheme.surfaceContainerLow, colorScheme.surfaceContainer),
            ),
            keyboardKeySurface = colorScheme.surfaceContainerLowest,
            keyboardModifierKeySurface = colorScheme.secondaryContainer,
            keyboardKeyOnSurface = colorScheme.onSurface,
            voiceActive = colorScheme.primary,
            voiceActiveContainer = colorScheme.primaryContainer,
            voiceActivePulse = colorScheme.primary.copy(alpha = 0.24f),
            voiceOnActive = colorScheme.onPrimary,
        )
    }

@Composable
fun CantoneseVoiceKeyboardTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  // Default to the hand-tuned brand palettes rather than wallpaper-based dynamic
  // color so existing previews/screenshot tests remain deterministic. Pass
  // themeId = KeyboardThemeId.MaterialYou (or dynamicColor = true) to enable
  // Android 12+ Material You dynamic theming.
  dynamicColor: Boolean = false,
  themeId: KeyboardThemeId = if (dynamicColor) KeyboardThemeId.MaterialYou else KeyboardThemeId.TurtleDefault,
  colorSchemeOverride: ColorScheme? = null,
  content: @Composable () -> Unit,
) {
  val useMaterialYou = themeId == KeyboardThemeId.MaterialYou
  val resolvedDynamicScheme = when {
    colorSchemeOverride != null -> colorSchemeOverride
    useMaterialYou && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
      val context = LocalContext.current
      if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    else -> null
  }
  val colorScheme = resolvedDynamicScheme ?: if (darkTheme) DarkColorScheme else LightColorScheme
  val brandColors = when {
    resolvedDynamicScheme != null -> materialYouBrandColors(resolvedDynamicScheme, darkTheme)
    darkTheme -> DarkBrandColors
    else -> LightBrandColors
  }

  CompositionLocalProvider(
    LocalBrandColors provides brandColors,
    LocalBrandTypography provides DefaultBrandTypography
  ) {
    MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
  }
}
