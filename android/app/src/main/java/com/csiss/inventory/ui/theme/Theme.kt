package com.csiss.inventory.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val CsissLightColorScheme = lightColorScheme(
    primary = CsissNavy,
    onPrimary = Color.White,
    primaryContainer = CsissIceContainer,
    onPrimaryContainer = CsissNavy,
    secondary = CsissIceBlue,
    onSecondary = CsissDarkNavy,
    secondaryContainer = CsissFrostSurface,
    onSecondaryContainer = CsissInk,
    background = CsissFrostBg,
    onBackground = CsissInk,
    surface = Color.White,
    onSurface = CsissInk,
    surfaceVariant = CsissFrostSurface,
    onSurfaceVariant = CsissSlate,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = CsissFrostBg,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = CsissFrostSurface,
    outline = CsissBorder,
    error = CsissDanger,
    onError = Color.White,
    errorContainer = CsissErrorBg,
    onErrorContainer = CsissDanger
)

@Composable
fun CSISSTheme(
    darkTheme: Boolean = false,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = CsissLightColorScheme,
        typography = Typography,
        content = content
    )
}
