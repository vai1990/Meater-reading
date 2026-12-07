package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R

val PlusJakartaSansFamily = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans, FontWeight.Bold)
)

val SpaceGroteskFamily = FontFamily(
    Font(R.font.space_grotesk, FontWeight.Medium),
    Font(R.font.space_grotesk, FontWeight.Bold)
)

val JetBrainsMonoFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Medium),
    Font(R.font.jetbrains_mono, FontWeight.Bold)
)

val NotoSansDevanagariFamily = FontFamily(
    Font(R.font.noto_sans_devanagari, FontWeight.Normal),
    Font(R.font.noto_sans_devanagari, FontWeight.Medium),
    Font(R.font.noto_sans_devanagari, FontWeight.SemiBold),
    Font(R.font.noto_sans_devanagari, FontWeight.Bold)
)

/**
 * Generates an auto-optimized Material 3 Typography that adapts smoothly
 * to device width (compact phones -> tablets) and script metrics
 * (Marathi Devanagari needs zero negative letter-spacing and slightly
 * taller line-heights so matras/velanti never clip).
 */
fun adaptiveTypography(
    scaleFactor: Float = 1f,
    isMarathi: Boolean = true
): Typography {
    val bodyFamily = if (isMarathi) NotoSansDevanagariFamily else PlusJakartaSansFamily
    val displayFamily = if (isMarathi) NotoSansDevanagariFamily else SpaceGroteskFamily
    val lineBoost = if (isMarathi) 1.12f else 1.0f
    val platformStyle = PlatformTextStyle(includeFontPadding = isMarathi)

    fun scaledSize(base: Float) = (base * scaleFactor).sp
    fun scaledLine(base: Float) = (base * scaleFactor * lineBoost).sp
    fun letterSpace(base: Float) = if (isMarathi) 0.sp else base.sp

    return Typography(
        displayLarge = TextStyle(
            fontFamily = displayFamily,
            fontWeight = FontWeight.Bold,
            fontSize = scaledSize(34f),
            lineHeight = scaledLine(42f),
            letterSpacing = letterSpace(-0.4f),
            platformStyle = platformStyle
        ),
        headlineMedium = TextStyle(
            fontFamily = displayFamily,
            fontWeight = FontWeight.Bold,
            fontSize = scaledSize(23f),
            lineHeight = scaledLine(31f),
            letterSpacing = letterSpace(-0.1f),
            platformStyle = platformStyle
        ),
        titleLarge = TextStyle(
            fontFamily = bodyFamily,
            fontWeight = FontWeight.Bold,
            fontSize = scaledSize(19f),
            lineHeight = scaledLine(26f),
            letterSpacing = 0.sp,
            platformStyle = platformStyle
        ),
        titleMedium = TextStyle(
            fontFamily = bodyFamily,
            fontWeight = FontWeight.Bold,
            fontSize = scaledSize(16f),
            lineHeight = scaledLine(23f),
            letterSpacing = letterSpace(0.1f),
            platformStyle = platformStyle
        ),
        titleSmall = TextStyle(
            fontFamily = bodyFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = scaledSize(14f),
            lineHeight = scaledLine(20f),
            letterSpacing = letterSpace(0.1f),
            platformStyle = platformStyle
        ),
        bodyLarge = TextStyle(
            fontFamily = bodyFamily,
            fontWeight = FontWeight.Normal,
            fontSize = scaledSize(15.5f),
            lineHeight = scaledLine(23f),
            letterSpacing = letterSpace(0.2f),
            platformStyle = platformStyle
        ),
        bodyMedium = TextStyle(
            fontFamily = bodyFamily,
            fontWeight = FontWeight.Normal,
            fontSize = scaledSize(14f),
            lineHeight = scaledLine(20f),
            letterSpacing = letterSpace(0.15f),
            platformStyle = platformStyle
        ),
        bodySmall = TextStyle(
            fontFamily = bodyFamily,
            fontWeight = FontWeight.Normal,
            fontSize = scaledSize(12f),
            lineHeight = scaledLine(17f),
            letterSpacing = letterSpace(0.15f),
            platformStyle = platformStyle
        ),
        labelLarge = TextStyle(
            fontFamily = bodyFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = scaledSize(13.5f),
            lineHeight = scaledLine(19f),
            letterSpacing = letterSpace(0.1f),
            platformStyle = platformStyle
        ),
        labelMedium = TextStyle(
            fontFamily = bodyFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = scaledSize(12f),
            lineHeight = scaledLine(16.5f),
            letterSpacing = letterSpace(0.2f),
            platformStyle = platformStyle
        ),
        labelSmall = TextStyle(
            fontFamily = bodyFamily,
            fontWeight = FontWeight.Medium,
            fontSize = scaledSize(11f),
            lineHeight = scaledLine(15.5f),
            letterSpacing = letterSpace(0.25f),
            platformStyle = platformStyle
        )
    )
}

val Typography = adaptiveTypography(scaleFactor = 1f, isMarathi = true)
