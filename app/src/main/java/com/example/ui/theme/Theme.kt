package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

enum class AppAccentTheme(
    val key: String,
    val label: String,
    val primaryDark: Color,
    val primaryLight: Color,
    val containerDark: Color,
    val onContainerDark: Color
) {
    CRIMSON("CRIMSON", "Crimson", Color(0xFFFF2D55), Color(0xFFE0244A), Color(0xFF2D1219), Color(0xFFFFB3C1)),
    CYAN("CYAN", "Cyan", Color(0xFF00D2FF), Color(0xFF0099CC), Color(0xFF0A2630), Color(0xFFA6EDFF)),
    EMERALD("EMERALD", "Emerald", Color(0xFF30D158), Color(0xFF1F9D43), Color(0xFF0E2916), Color(0xFFA6F4BC)),
    VIOLET("VIOLET", "Violet", Color(0xFFBF5AF2), Color(0xFF8944AB), Color(0xFF251230), Color(0xFFE6C2FF)),
    AMBER("AMBER", "Amber", Color(0xFFFF9F0A), Color(0xFFD97706), Color(0xFF2E1E06), Color(0xFFFFD699)),
    MONOCHROME("MONOCHROME", "Mono", Color(0xFFFFFFFF), Color(0xFF1C1C1E), Color(0xFF242428), Color(0xFFFFFFFF));

    companion object {
        fun fromKey(key: String): AppAccentTheme = entries.firstOrNull { it.key == key } ?: CRIMSON
    }
}

val ClipVaultShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun ClipVaultTheme(
    darkTheme: Boolean = true,
    accentKey: String = "CRIMSON",
    content: @Composable () -> Unit
) {
    val accent = AppAccentTheme.fromKey(accentKey)
    val isMonoDark = darkTheme && accent == AppAccentTheme.MONOCHROME

    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = accent.primaryDark,
            onPrimary = if (isMonoDark) Color.Black else Color.White,
            primaryContainer = accent.containerDark,
            onPrimaryContainer = accent.onContainerDark,
            secondary = LuminousMint,
            onSecondary = Color(0xFF04220D),
            secondaryContainer = MintContainerDark,
            onSecondaryContainer = OnMintContainerDark,
            tertiary = WarmAmber,
            onTertiary = Color(0xFF281800),
            tertiaryContainer = AmberContainerDark,
            onTertiaryContainer = OnAmberContainerDark,
            background = ObsidianBg,
            onBackground = TextPrimaryDark,
            surface = ObsidianSurface,
            onSurface = TextPrimaryDark,
            surfaceVariant = ObsidianSurfaceVariant,
            onSurfaceVariant = TextSecondaryDark,
            surfaceContainerLow = ObsidianSurface,
            surfaceContainer = ObsidianSurfaceVariant,
            surfaceContainerHigh = ObsidianCardElevated,
            outline = ObsidianOutline,
            outlineVariant = Color(0xFF1D1D22),
            error = Color(0xFFFF453A),
            onError = Color(0xFF2B0504),
            errorContainer = Color(0xFF331111),
            onErrorContainer = Color(0xFFFFB4AB)
        )
    } else {
        lightColorScheme(
            primary = accent.primaryLight,
            onPrimary = Color.White,
            primaryContainer = accent.primaryLight.copy(alpha = 0.14f),
            onPrimaryContainer = accent.primaryLight,
            secondary = Color(0xFF248A3D),
            onSecondary = Color.White,
            secondaryContainer = MintContainerLight,
            onSecondaryContainer = OnMintContainerLight,
            tertiary = Color(0xFFD97706),
            onTertiary = Color.White,
            tertiaryContainer = AmberContainerLight,
            onTertiaryContainer = OnAmberContainerLight,
            background = LightBg,
            onBackground = TextPrimaryLight,
            surface = LightSurface,
            onSurface = TextPrimaryLight,
            surfaceVariant = LightSurfaceVariant,
            onSurfaceVariant = TextSecondaryLight,
            surfaceContainerLow = LightSurface,
            surfaceContainer = LightSurfaceVariant,
            surfaceContainerHigh = Color(0xFFE4E4EA),
            outline = LightOutline,
            outlineVariant = Color(0xFFE6E6EC),
            error = Color(0xFFFF3B30),
            onError = Color.White,
            errorContainer = Color(0xFFFFE5E5),
            onErrorContainer = Color(0xFF7F1D1D)
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = ClipVaultTypography,
        shapes = ClipVaultShapes,
        content = content
    )
}
