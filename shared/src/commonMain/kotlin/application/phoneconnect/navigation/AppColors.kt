package application.phoneconnect.navigation

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

private val lightPalette =
    lightColorScheme(
        primary = Color(0xFF215CCC),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFDCE7FF),
        onPrimaryContainer = Color(0xFF12326B),
        secondary = Color(0xFF176B68),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFD0F2EC),
        onSecondaryContainer = Color(0xFF003B35),
        tertiary = Color(0xFF7752A3),
        background = Color(0xFFF6F8FC),
        onBackground = Color(0xFF192438),
        surface = Color.White,
        onSurface = Color(0xFF192438),
        onSurfaceVariant = Color(0xFF46556D),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFF0F4FB),
        surfaceContainer = Color(0xFFEAF0F9),
        surfaceContainerHigh = Color(0xFFE3EBF7),
        surfaceContainerHighest = Color(0xFFDCE5F2),
        outline = Color(0xFF73819A),
        outlineVariant = Color(0xFFCCD6E6),
    )

private val darkPalette =
    darkColorScheme(
        primary = Color(0xFFAAC7FF),
        onPrimary = Color(0xFF082B68),
        primaryContainer = Color(0xFF1C4485),
        onPrimaryContainer = Color(0xFFDCE7FF),
        secondary = Color(0xFF81D5C6),
        onSecondary = Color(0xFF003A32),
        secondaryContainer = Color(0xFF145248),
        onSecondaryContainer = Color(0xFFAAF2E2),
        tertiary = Color(0xFFD6BAFF),
        background = Color(0xFF0F1726),
        onBackground = Color(0xFFE2E8F4),
        surface = Color(0xFF141E30),
        onSurface = Color(0xFFE2E8F4),
        onSurfaceVariant = Color(0xFFBFCADE),
        surfaceContainerLowest = Color(0xFF0F1726),
        surfaceContainerLow = Color(0xFF18243A),
        surfaceContainer = Color(0xFF1D2A41),
        surfaceContainerHigh = Color(0xFF24324B),
        surfaceContainerHighest = Color(0xFF2D3D58),
        outline = Color(0xFF8B9AB4),
        outlineVariant = Color(0xFF3C4B64),
    )

internal fun appColors(dark: Boolean) = if (dark) darkPalette else lightPalette
