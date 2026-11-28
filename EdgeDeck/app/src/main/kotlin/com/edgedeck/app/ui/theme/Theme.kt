package com.edgedeck.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Strictly monochrome. Errors are white/light gray and conveyed with icons + text. */
private val CarbonColorScheme = darkColorScheme(
    primary = Carbon.White,
    onPrimary = Carbon.Black,
    primaryContainer = Carbon.Steel,
    onPrimaryContainer = Carbon.White,
    inversePrimary = Carbon.Black,
    secondary = Carbon.LightGray,
    onSecondary = Carbon.Black,
    secondaryContainer = Carbon.Steel,
    onSecondaryContainer = Carbon.White,
    tertiary = Carbon.Gray,
    onTertiary = Carbon.Black,
    tertiaryContainer = Carbon.Graphite,
    onTertiaryContainer = Carbon.White,
    background = Carbon.Black,
    onBackground = Carbon.White,
    surface = Carbon.Charcoal,
    onSurface = Carbon.White,
    surfaceVariant = Carbon.Graphite,
    onSurfaceVariant = Carbon.LightGray,
    surfaceTint = Color.Transparent,
    inverseSurface = Carbon.White,
    inverseOnSurface = Carbon.Black,
    error = Carbon.White,
    onError = Carbon.Black,
    errorContainer = Carbon.Steel,
    onErrorContainer = Carbon.White,
    outline = Carbon.Steel,
    outlineVariant = Carbon.Graphite,
    scrim = Carbon.Black,
    surfaceBright = Carbon.Graphite,
    surfaceDim = Carbon.NearBlack,
    surfaceContainerLowest = Carbon.Black,
    surfaceContainerLow = Carbon.NearBlack,
    surfaceContainer = Carbon.Charcoal,
    surfaceContainerHigh = Carbon.Graphite,
    surfaceContainerHighest = Carbon.Steel,
)

/** Always dark: the carbon design has no light variant. */
@Composable
fun EdgeDeckTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CarbonColorScheme,
        typography = EdgeDeckTypography,
        shapes = EdgeDeckShapes,
        content = content,
    )
}
