package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp

internal val EditorialLightColorScheme = lightColorScheme(
    primary = TerracottaPrimary,
    onPrimary = PaperSurface,
    primaryContainer = TerracottaContainer,
    onPrimaryContainer = OnTerracottaContainer,
    secondary = ForestSageSecondary,
    onSecondary = PaperSurface,
    secondaryContainer = ForestSageContainer,
    onSecondaryContainer = OnForestSageContainer,
    tertiary = WarmOchreTertiary,
    onTertiary = PaperSurface,
    tertiaryContainer = WarmOchreContainer,
    onTertiaryContainer = OnWarmOchreContainer,
    background = PaperBackground,
    onBackground = EditorialInk,
    surface = PaperSurface,
    onSurface = EditorialInk,
    surfaceVariant = PaperSurfaceVariant,
    onSurfaceVariant = EditorialInkSecondary,
    outline = PaperOutline,
    outlineVariant = PaperOutlineSubtle,
    error = EditorialError,
    errorContainer = EditorialErrorContainer,
)

internal val EditorialDarkColorScheme = darkColorScheme(
    primary = DarkTerracotta,
    onPrimary = DarkPaperBackground,
    primaryContainer = DarkTerracottaContainer,
    onPrimaryContainer = DarkInk,
    secondary = DarkSage,
    onSecondary = DarkPaperBackground,
    secondaryContainer = DarkSageContainer,
    onSecondaryContainer = DarkInk,
    tertiary = DarkOchre,
    onTertiary = DarkPaperBackground,
    tertiaryContainer = DarkOchreContainer,
    onTertiaryContainer = DarkInk,
    background = DarkPaperBackground,
    onBackground = DarkInk,
    surface = DarkPaperSurface,
    onSurface = DarkInk,
    surfaceVariant = DarkPaperSurfaceVariant,
    onSurfaceVariant = DarkInkSecondary,
    outline = DarkPaperOutline,
    outlineVariant = DarkPaperOutline,
)

val EditorialShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

val LocalIsDarkTheme = staticCompositionLocalOf { false }

@Composable
fun MyKeepTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) EditorialDarkColorScheme else EditorialLightColorScheme
    CompositionLocalProvider(LocalIsDarkTheme provides darkTheme) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = EditorialShapes,
            content = content
        )
    }
}
