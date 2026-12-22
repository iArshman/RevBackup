package com.revbackup.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.revbackup.app.R

/**
 * Swift Backup's exact 3-weight Geist typeface family (Regular 400, Medium 500, Bold 700) + Geist Mono.
 * Preserved 100% intact for AppThemeStyle.SWIFT.
 */
val GeistFontFamily = FontFamily(
    Font(R.font.geist, FontWeight.Normal),
    Font(R.font.geist_500, FontWeight.Medium),
    Font(R.font.geist_500, FontWeight.SemiBold),
    Font(R.font.geist_700, FontWeight.Bold)
)

/** Brand and plain families both use Geist so every screen matches Swift Backup's typeface. */
val ExpressiveBrandFontFamily: FontFamily = GeistFontFamily
val ExpressivePlainFontFamily: FontFamily = GeistFontFamily

val DisplayFontFamily: FontFamily = ExpressiveBrandFontFamily
val BodyFontFamily: FontFamily = ExpressivePlainFontFamily
val SwiftFontFamily: FontFamily = GeistFontFamily

val MonoFontFamily = FontFamily(
    Font(R.font.geist_mono, FontWeight.Normal),
    Font(R.font.geist_mono_500, FontWeight.Medium),
    Font(R.font.geist_mono_500, FontWeight.SemiBold),
    Font(R.font.geist_mono_700, FontWeight.Bold)
)

/** Enforce tabular (fixed-width) numerals so counters, percentages, and timers never jitter horizontally. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

private fun role(
    family: FontFamily,
    weight: FontWeight,
    size: Float,
    line: Float,
    tracking: Float = 0f
) = TextStyle(
    fontFamily = family,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp
)

/**
 * Universal typography scale matched 1:1 to Swift Backup v5.1.1 dimens.xml & styles.xml.
 * Preserved 100% untouched for Swift theme (and verified by SwiftParityUiAndServiceAcceptanceTest).
 */
private fun buildSwiftTypography(display: FontFamily, body: FontFamily) = Typography(
    displayLarge = role(display, FontWeight.Normal, 48f, 54f, -0.25f),
    displayMedium = role(display, FontWeight.Normal, 38f, 44f),
    displaySmall = role(display, FontWeight.Medium, 32f, 38f),
    headlineLarge = role(display, FontWeight.Medium, 24f, 30f),
    headlineMedium = role(display, FontWeight.Medium, 20f, 26f),
    headlineSmall = role(display, FontWeight.Medium, 18f, 24f),
    titleLarge = role(display, FontWeight.Medium, 18f, 24f),
    titleMedium = role(body, FontWeight.Medium, 16f, 22f, 0f),
    titleSmall = role(body, FontWeight.Medium, 14f, 20f, 0f),
    bodyLarge = role(body, FontWeight.Normal, 16f, 22f, 0f),
    bodyMedium = role(body, FontWeight.Normal, 14f, 20f, 0f),
    bodySmall = role(body, FontWeight.Normal, 13f, 18f, 0.05f),
    labelLarge = role(body, FontWeight.Medium, 14f, 19f, 0.05f),
    labelMedium = role(body, FontWeight.Medium, 12f, 16f, 0.4f),
    labelSmall = role(body, FontWeight.Medium, 11f, 15f, 0.3f)
)

/**
 * Global type scale: identical to Swift Backup's (Geist, 18/16/14/13/12/11sp roles).
 * Used by every theme so font sizes are the same on all screens.
 */
val M3ExpressiveTypography = buildSwiftTypography(GeistFontFamily, GeistFontFamily)

/** Emphasized variant: same sizes as the base scale, heavier weights for primary actions and badges. */
val M3EmphasizedTypography = buildSwiftTypography(GeistFontFamily, GeistFontFamily).let { t ->
    t.copy(
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.Bold),
        titleSmall = t.titleSmall.copy(fontWeight = FontWeight.Bold),
        bodyLarge = t.bodyLarge.copy(fontWeight = FontWeight.Medium),
        bodyMedium = t.bodyMedium.copy(fontWeight = FontWeight.Medium),
        bodySmall = t.bodySmall.copy(fontWeight = FontWeight.Medium),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.Bold),
        labelMedium = t.labelMedium.copy(fontWeight = FontWeight.Bold),
        labelSmall = t.labelSmall.copy(fontWeight = FontWeight.Bold)
    )
}

/** Exact Swift Backup Geist typography (kept untouched for Swift theme). */
val SwiftTypography = buildSwiftTypography(SwiftFontFamily, SwiftFontFamily)

/** Legacy alias pointing to M3 Expressive baseline typography. */
val Typography = M3ExpressiveTypography

/** CompositionLocal providing the active Emphasized typography set (M3EmphasizedTypography or SwiftTypography). */
val LocalEmphasizedTypography = staticCompositionLocalOf { M3EmphasizedTypography }

val MaterialTheme.emphasizedTypography: Typography
    @Composable
    @ReadOnlyComposable
    get() = LocalEmphasizedTypography.current
