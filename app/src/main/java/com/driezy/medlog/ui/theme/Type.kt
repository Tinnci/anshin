package com.driezy.medlog.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.driezy.medlog.R
import com.driezy.medlog.data.repository.FontMode

/**
 * Creates a single-style [FontFamily] backed by the open-source Google Sans Flex
 * variable font with explicit axis coordinates (`wght`, `ROND`, `opsz`, `wdth`, `slnt`).
 */
fun googleSansFlexVariableFamily(
    weight: FontWeight = FontWeight.Normal,
    roundness: Float = 0f,
    opticalSize: Float = 14f,
    width: Float = 100f,
    slant: Float = 0f,
): FontFamily = FontFamily(
    Font(
        resId = R.font.google_sans_flex_variable,
        weight = weight,
        variationSettings = FontVariation.Settings(
            FontVariation.weight(weight.weight),
            FontVariation.Setting("ROND", roundness.coerceIn(0f, 100f)),
            FontVariation.Setting("opsz", opticalSize.coerceIn(6f, 144f)),
            FontVariation.Setting("wdth", width.coerceIn(25f, 151f)),
            FontVariation.Setting("slnt", slant.coerceIn(-10f, 0f)),
        ),
    ),
)

private fun variableSlice(weight: FontWeight, roundness: Float, opticalSize: Float): Font = Font(
    resId = R.font.google_sans_flex_variable,
    weight = weight,
    variationSettings = FontVariation.Settings(
        FontVariation.weight(weight.weight),
        FontVariation.Setting("ROND", roundness),
        FontVariation.Setting("opsz", opticalSize),
    ),
)

val MedLogFontFamily = FontFamily(
    variableSlice(FontWeight.Normal, roundness = 0f, opticalSize = 14f),
    variableSlice(FontWeight.Medium, roundness = 0f, opticalSize = 14f),
    variableSlice(FontWeight.SemiBold, roundness = 0f, opticalSize = 18f),
    variableSlice(FontWeight.Bold, roundness = 0f, opticalSize = 20f),
)

/** Expressive M3E font family with softened rounded terminals (`ROND=50`) and display `opsz`. */
val MedLogEmphasizedFontFamily = FontFamily(
    variableSlice(FontWeight.Normal, roundness = 50f, opticalSize = 20f),
    variableSlice(FontWeight.Medium, roundness = 50f, opticalSize = 24f),
    variableSlice(FontWeight.SemiBold, roundness = 50f, opticalSize = 24f),
    variableSlice(FontWeight.Bold, roundness = 50f, opticalSize = 28f),
)

private fun FontMode.resolvedFontFamily(emphasized: Boolean = false): FontFamily? = when (this) {
    FontMode.SYSTEM -> null
    FontMode.ANSHIN -> if (emphasized) MedLogEmphasizedFontFamily else MedLogFontFamily
}

// ═══════════════════════════════════════════════════════════════════════════════
// M3 Baseline Typography — 15 styles
// ═══════════════════════════════════════════════════════════════════════════════

fun medLogTypography(fontMode: FontMode): Typography {
    val fontFamily = fontMode.resolvedFontFamily()
    return Typography(
        // ── Display ──────────────────────────────────────────────────────────────
        displayLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 57.sp,
            lineHeight = 64.sp,
            letterSpacing = 0.sp,
        ),
        displayMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 45.sp,
            lineHeight = 52.sp,
            letterSpacing = 0.sp,
        ),
        displaySmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 36.sp,
            lineHeight = 44.sp,
            letterSpacing = 0.sp,
        ),
        // ── Headline ─────────────────────────────────────────────────────────────
        headlineLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 32.sp,
            lineHeight = 40.sp,
            letterSpacing = 0.sp,
        ),
        headlineMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 28.sp,
            lineHeight = 36.sp,
            letterSpacing = 0.sp,
        ),
        headlineSmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 24.sp,
            lineHeight = 32.sp,
            letterSpacing = 0.sp,
        ),
        // ── Title ────────────────────────────────────────────────────────────────
        titleLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 22.sp,
            lineHeight = 28.sp,
            letterSpacing = 0.sp,
        ),
        titleMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            letterSpacing = 0.15.sp,
        ),
        titleSmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.1.sp,
        ),
        // ── Label ────────────────────────────────────────────────────────────────
        labelLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.1.sp,
        ),
        labelMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.5.sp,
        ),
        labelSmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.5.sp,
        ),
        // ── Body ─────────────────────────────────────────────────────────────────
        bodyLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            letterSpacing = 0.5.sp,
        ),
        bodyMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.25.sp,
        ),
        bodySmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.4.sp,
        ),
    )
}

val MedLogTypography = medLogTypography(FontMode.ANSHIN)

// ═══════════════════════════════════════════════════════════════════════════════
// M3 Expressive — Emphasized Typography (15 styles)
// Heavier weight + minor tracking adjustments vs baseline.
// Use for: selected state, primary actions, bold headlines, emphasis moments.
// ═══════════════════════════════════════════════════════════════════════════════

@Immutable
data class EmphasizedTypography(
    val displayLarge: TextStyle,
    val displayMedium: TextStyle,
    val displaySmall: TextStyle,
    val headlineLarge: TextStyle,
    val headlineMedium: TextStyle,
    val headlineSmall: TextStyle,
    val titleLarge: TextStyle,
    val titleMedium: TextStyle,
    val titleSmall: TextStyle,
    val labelLarge: TextStyle,
    val labelMedium: TextStyle,
    val labelSmall: TextStyle,
    val bodyLarge: TextStyle,
    val bodyMedium: TextStyle,
    val bodySmall: TextStyle,
)

fun medLogEmphasizedTypography(fontMode: FontMode): EmphasizedTypography {
    val fontFamily = fontMode.resolvedFontFamily(emphasized = true)
    return EmphasizedTypography(
        // ── Display (Emphasized) ─────────────────────────────────────────────────
        displayLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 57.sp,
            lineHeight = 64.sp,
            letterSpacing = 0.sp,
        ),
        displayMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 45.sp,
            lineHeight = 52.sp,
            letterSpacing = 0.sp,
        ),
        displaySmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 36.sp,
            lineHeight = 44.sp,
            letterSpacing = 0.sp,
        ),
        // ── Headline (Emphasized) ────────────────────────────────────────────────
        headlineLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 32.sp,
            lineHeight = 40.sp,
            letterSpacing = 0.sp,
        ),
        headlineMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 28.sp,
            lineHeight = 36.sp,
            letterSpacing = 0.sp,
        ),
        headlineSmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 24.sp,
            lineHeight = 32.sp,
            letterSpacing = 0.sp,
        ),
        // ── Title (Emphasized) ───────────────────────────────────────────────────
        titleLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 22.sp,
            lineHeight = 28.sp,
            letterSpacing = 0.sp,
        ),
        titleMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            letterSpacing = 0.15.sp,
        ),
        titleSmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.1.sp,
        ),
        // ── Label (Emphasized) ───────────────────────────────────────────────────
        labelLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.1.sp,
        ),
        labelMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.5.sp,
        ),
        labelSmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.5.sp,
        ),
        // ── Body (Emphasized) ────────────────────────────────────────────────────
        bodyLarge = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            letterSpacing = 0.5.sp,
        ),
        bodyMedium = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.25.sp,
        ),
        bodySmall = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.4.sp,
        ),
    )
}

val MedLogEmphasizedTypography = medLogEmphasizedTypography(FontMode.ANSHIN)

@Immutable
data class EditorialTypography(
    val progressNumeral: TextStyle,
    val progressTotal: TextStyle,
    val celebrationWord: TextStyle,
)

fun medLogEditorialTypography(fontMode: FontMode): EditorialTypography {
    val fontFamily = fontMode.resolvedFontFamily()
    return EditorialTypography(
        progressNumeral = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 72.sp,
            lineHeight = 72.sp,
            letterSpacing = 0.sp,
        ),
        progressTotal = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 28.sp,
            lineHeight = 32.sp,
            letterSpacing = 0.sp,
        ),
        celebrationWord = TextStyle(
            fontFamily = fontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 44.sp,
            lineHeight = 48.sp,
            letterSpacing = 0.sp,
        ),
    )
}

val MedLogEditorialTypography = medLogEditorialTypography(FontMode.ANSHIN)

val LocalEmphasizedTypography = staticCompositionLocalOf { MedLogEmphasizedTypography }
val LocalEditorialTypography = staticCompositionLocalOf { MedLogEditorialTypography }
