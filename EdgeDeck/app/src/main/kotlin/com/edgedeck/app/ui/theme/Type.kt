package com.edgedeck.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

private val base = Typography()

private fun TextStyle.tight(spacing: Double = -0.01) = copy(
    fontFamily = FontFamily.Default,
    letterSpacing = spacing.em,
)

val EdgeDeckTypography = Typography(
    displayLarge = base.displayLarge.tight(-0.02),
    displayMedium = base.displayMedium.tight(-0.02),
    displaySmall = base.displaySmall.tight(-0.02),
    headlineLarge = base.headlineLarge.tight(-0.02),
    headlineMedium = base.headlineMedium.tight(-0.015),
    headlineSmall = base.headlineSmall.tight(-0.015),
    titleLarge = base.titleLarge.tight().copy(fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.tight().copy(fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.tight().copy(fontWeight = FontWeight.Medium),
    bodyLarge = base.bodyLarge.tight(0.0),
    bodyMedium = base.bodyMedium.tight(0.0),
    bodySmall = base.bodySmall.tight(0.0),
    labelLarge = base.labelLarge.tight(0.01).copy(fontWeight = FontWeight.Medium),
    labelMedium = base.labelMedium.tight(0.04).copy(fontWeight = FontWeight.Medium),
    // Small uppercase labels (section titles, metric source tags).
    labelSmall = base.labelSmall.copy(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.1.em,
    ),
)

/** Tag style: monospaced, tiny, wide tracking. Used for RUNTIME / WALL CLOCK / ANDROID API. */
val TagTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Medium,
    fontSize = 9.sp,
    letterSpacing = 0.08.em,
)

/** Numbers line up in columns. */
val MetricValueStyle = TextStyle(
    fontFamily = FontFamily.Default,
    fontWeight = FontWeight.SemiBold,
    fontSize = 14.sp,
    fontFeatureSettings = "tnum",
)
