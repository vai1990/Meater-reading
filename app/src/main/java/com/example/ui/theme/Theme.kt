package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.util.AppVisualTheme

private fun colorSchemeForVisualTheme(theme: AppVisualTheme): ColorScheme {
    val primary = Color(theme.primaryHex)
    val secondary = Color(theme.secondaryHex)
    val bg = Color(theme.backgroundHex)
    val surf = Color(theme.surfaceHex)
    val surfVar = Color(theme.surfaceVariantHex)

    return if (theme.isDark) {
        darkColorScheme(
            primary = primary,
            onPrimary = Color(0xFF042F2E),
            primaryContainer = Color(0xFF1E3A8A),
            onPrimaryContainer = Color(0xFFE0F2FE),
            secondary = secondary,
            onSecondary = Color(0xFF022C22),
            secondaryContainer = Color(0xFF064E3B),
            onSecondaryContainer = Color(0xFFD1FAE5),
            tertiary = Color(0xFFF59E0B),
            onTertiary = Color(0xFF451A03),
            tertiaryContainer = Color(0xFF78350F),
            onTertiaryContainer = Color(0xFFFEF3C7),
            background = bg,
            surface = surf,
            surfaceVariant = surfVar,
            outline = Color(0xFF64748B),
            onBackground = Color(0xFFF1F5F9),
            onSurface = Color(0xFFF8FAFC),
            onSurfaceVariant = Color(0xFFCBD5E1)
        )
    } else {
        lightColorScheme(
            primary = primary,
            onPrimary = Color.White,
            primaryContainer = surfVar,
            onPrimaryContainer = Color(theme.headerStartHex),
            secondary = secondary,
            onSecondary = Color.White,
            secondaryContainer = surfVar.copy(alpha = 0.7f),
            onSecondaryContainer = Color(theme.headerStartHex),
            tertiary = CyanTertiary,
            onTertiary = CyanOnTertiary,
            tertiaryContainer = CyanTertiaryContainer,
            onTertiaryContainer = CyanOnTertiaryContainer,
            background = bg,
            surface = surf,
            surfaceVariant = surfVar.copy(alpha = 0.45f),
            outline = LightOutline,
            onBackground = Color(0xFF0F172A),
            onSurface = Color(0xFF0F172A),
            onSurfaceVariant = Color(0xFF334155)
        )
    }
}

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    visualTheme: AppVisualTheme = AppVisualTheme.CYBER_DARK,
    isMarathi: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = remember(visualTheme) { colorSchemeForVisualTheme(visualTheme) }
    val currentDensity = LocalDensity.current

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Auto-optimize typography scale based on container width & clamp extreme system font scales
        val widthScale = when {
            maxWidth < 360.dp -> 0.90f
            maxWidth < 405.dp -> 0.96f
            maxWidth >= 600.dp -> 1.08f
            else -> 1.0f
        }
        val safeFontScale = currentDensity.fontScale.coerceIn(0.85f, 1.22f)
        val optimizedDensity = remember(currentDensity.density, safeFontScale) {
            Density(density = currentDensity.density, fontScale = safeFontScale)
        }
        val optimizedTypography = remember(widthScale, isMarathi) {
            adaptiveTypography(scaleFactor = widthScale, isMarathi = isMarathi)
        }

        CompositionLocalProvider(LocalDensity provides optimizedDensity) {
            MaterialTheme(
                colorScheme = colorScheme,
                typography = optimizedTypography,
                content = content
            )
        }
    }
}
