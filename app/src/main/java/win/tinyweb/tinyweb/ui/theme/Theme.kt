package win.tinyweb.tinyweb.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Colors with no direct Material 3 role, read via [LocalTinyWebColors]. */
data class TinyWebExtraColors(
    val groupedBackground: Color,
    val card: Color,
    val elevated: Color,
    val secondaryText: Color,
    val separator: Color,
    val ownBubble: Color,
    val ownBubbleText: Color,
    val theirBubble: Color,
    val theirBubbleText: Color,
    val success: Color,
    val isDark: Boolean,
)

private val LightExtras = TinyWebExtraColors(
    groupedBackground = LightGroupedBackground,
    card = LightCard,
    elevated = LightElevated,
    secondaryText = LightSecondaryText,
    separator = LightSeparator,
    ownBubble = BrandBlue,
    ownBubbleText = Color.White,
    theirBubble = LightTheirBubble,
    theirBubbleText = LightPrimaryText,
    success = LightSuccess,
    isDark = false,
)

private val DarkExtras = TinyWebExtraColors(
    groupedBackground = DarkGroupedBackground,
    card = DarkCard,
    elevated = DarkElevated,
    secondaryText = DarkSecondaryText,
    separator = DarkSeparator,
    ownBubble = BrandBlue,
    ownBubbleText = Color.White,
    theirBubble = DarkTheirBubble,
    theirBubbleText = DarkPrimaryText,
    success = DarkSuccess,
    isDark = true,
)

val LocalTinyWebColors = staticCompositionLocalOf { LightExtras }

private val LightColorScheme = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = BrandBlueLightContainer,
    onPrimaryContainer = LightPrimaryText,
    secondary = BrandBlue,
    onSecondary = Color.White,
    secondaryContainer = LightGroupedBackground,
    onSecondaryContainer = LightPrimaryText,
    tertiary = BrandBlue,
    onTertiary = Color.White,
    tertiaryContainer = LightGroupedBackground,
    onTertiaryContainer = LightPrimaryText,
    background = LightGroupedBackground,
    onBackground = LightPrimaryText,
    surface = LightCard,
    onSurface = LightPrimaryText,
    surfaceVariant = LightGroupedBackground,
    onSurfaceVariant = LightSecondaryText,
    surfaceTint = LightCard,
    inverseSurface = DarkCard,
    inverseOnSurface = DarkPrimaryText,
    inversePrimary = BrandBlue,
    error = LightError,
    onError = Color.White,
    errorContainer = Color(0xFFFFE9E8),
    onErrorContainer = LightError,
    outline = LightSeparator,
    outlineVariant = LightSeparator,
    scrim = Color.Black,
    surfaceBright = LightCard,
    surfaceDim = LightGroupedBackground,
    surfaceContainerLowest = LightCard,
    surfaceContainerLow = LightCard,
    surfaceContainer = LightGroupedBackground,
    surfaceContainerHigh = LightTheirBubble,
    surfaceContainerHighest = LightTheirBubble,
)

private val DarkColorScheme = darkColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = BrandBlueDarkContainer,
    onPrimaryContainer = DarkPrimaryText,
    secondary = BrandBlue,
    onSecondary = Color.White,
    secondaryContainer = DarkCard,
    onSecondaryContainer = DarkPrimaryText,
    tertiary = BrandBlue,
    onTertiary = Color.White,
    tertiaryContainer = DarkCard,
    onTertiaryContainer = DarkPrimaryText,
    background = DarkGroupedBackground,
    onBackground = DarkPrimaryText,
    surface = DarkCard,
    onSurface = DarkPrimaryText,
    surfaceVariant = DarkElevated,
    onSurfaceVariant = DarkSecondaryText,
    surfaceTint = DarkCard,
    inverseSurface = LightCard,
    inverseOnSurface = LightPrimaryText,
    inversePrimary = BrandBlue,
    error = DarkError,
    onError = Color.White,
    errorContainer = Color(0xFF3D1512),
    onErrorContainer = DarkError,
    outline = DarkSeparator,
    outlineVariant = DarkSeparator,
    scrim = Color.Black,
    surfaceBright = DarkElevated,
    surfaceDim = DarkBackground,
    surfaceContainerLowest = DarkBackground,
    surfaceContainerLow = DarkCard,
    surfaceContainer = DarkCard,
    surfaceContainerHigh = DarkElevated,
    surfaceContainerHighest = DarkElevated,
)

// Generously rounded iOS-style shapes. Every step is a fixed radius:
// Material 3 draws dialogs and bottom sheets with extraLarge, so a
// percentage there (it was 50%) turned every dialog into a circle that
// cut off its title and buttons. Buttons are pills on their own.
internal val TinyWebShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * Single app theme. Fixed palette in both modes — Material You dynamic
 * color is deliberately never used.
 */
@Composable
fun TinyWebTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val extras = if (darkTheme) DarkExtras else LightExtras
    CompositionLocalProvider(LocalTinyWebColors provides extras) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = TinyWebTypography,
            shapes = TinyWebShapes,
            content = content,
        )
    }
}
