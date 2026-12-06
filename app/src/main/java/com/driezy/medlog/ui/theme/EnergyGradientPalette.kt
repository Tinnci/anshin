package com.driezy.medlog.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlin.math.abs

/**
 * Hue-shifting "1 + 1 = 3" Energy color tokens derived from the active [ColorScheme].
 *
 * Instead of linearly interpolating a brand color toward white (which creates chalky,
 * desaturated midpoints in RGB), each stop rotates Hue toward a luminous neighbor
 * (teal/green -> cyan, blue -> periwinkle/cyan, amber/red -> warm coral/pink) while
 * lifting lightness and preserving chroma.
 *
 * Reserve these gradients strictly for active AI states, voice listening, and key
 * accent moments so 85–90% of the UI stays on neutral `surfaceContainer` layers.
 */
@Immutable
data class EnergyGradientPalette(
    val coreStop: Color,
    val bridgeStop: Color,
    val highlightStop: Color,
    val overlapTint: Color,
) {
    val stops: List<Color>
        get() = listOf(coreStop, bridgeStop, highlightStop)

    fun linearBrush(start: Offset = Offset.Zero, end: Offset = Offset.Infinite): Brush =
        Brush.linearGradient(colors = stops, start = start, end = end)

    fun horizontalBrush(): Brush = Brush.horizontalGradient(colors = stops)

    fun sweepBrush(): Brush = Brush.sweepGradient(
        colors = listOf(coreStop, bridgeStop, highlightStop, overlapTint, coreStop),
    )
}

/**
 * Derives a hue-shifted Energy gradient palette from [ColorScheme.primary] and
 * [ColorScheme.tertiary], adapting lightness and chroma for light vs. dark surfaces.
 */
fun ColorScheme.energyGradient(isDark: Boolean): EnergyGradientPalette {
    val shiftDirection = preferredHueShiftDirection(primary)
    val coreStop = rotateHueAndLuminance(
        base = primary,
        hueShiftDegrees = 0f,
        targetLightness = if (isDark) 0.64f else 0.44f,
        chromaScale = 1.12f,
    )
    val bridgeStop = rotateHueAndLuminance(
        base = primary,
        hueShiftDegrees = shiftDirection * BRIDGE_HUE_SHIFT_DEGREES,
        targetLightness = if (isDark) 0.72f else 0.56f,
        chromaScale = 1.18f,
    )
    val highlightStop = rotateHueAndLuminance(
        base = primary,
        hueShiftDegrees = shiftDirection * HIGHLIGHT_HUE_SHIFT_DEGREES,
        targetLightness = if (isDark) 0.80f else 0.70f,
        chromaScale = 1.15f,
    )
    val overlapTint = rotateHueAndLuminance(
        base = tertiary,
        hueShiftDegrees = shiftDirection * OVERLAP_HUE_SHIFT_DEGREES,
        targetLightness = if (isDark) 0.76f else 0.62f,
        chromaScale = 1.20f,
    )
    return EnergyGradientPalette(
        coreStop = coreStop,
        bridgeStop = bridgeStop,
        highlightStop = highlightStop,
        overlapTint = overlapTint,
    )
}

/**
 * Rotates [base]'s HSL hue by [hueShiftDegrees] while moving lightness toward
 * [targetLightness] and scaling saturation by [chromaScale] (clamped to `[0, 1]`).
 */
internal fun rotateHueAndLuminance(
    base: Color,
    hueShiftDegrees: Float,
    targetLightness: Float,
    chromaScale: Float = 1f,
): Color {
    val hsl = rgbToHsl(base.red, base.green, base.blue)
    val shiftedHue = ((hsl[0] + hueShiftDegrees) % 360f + 360f) % 360f
    val boostedSat = (hsl[1] * chromaScale).coerceIn(MIN_ENERGY_SATURATION, 0.92f)
    val clampedLight = targetLightness.coerceIn(0.15f, 0.90f)
    return hslToColor(shiftedHue, boostedSat, clampedLight, base.alpha)
}

/**
 * Chooses the luminous neighbor direction following Google's Energy hue-shifting pairs:
 * - Red/Amber/Yellow (0°..70°, 330°..360°): bend toward warm coral/pink (-1)
 * - Green/Teal (70°..205°): rotate toward luminous cyan (+1)
 * - Blue/Indigo (205°..330°): bend toward electric cyan/periwinkle (-1)
 */
internal fun preferredHueShiftDirection(color: Color): Float {
    val hue = rgbToHsl(color.red, color.green, color.blue)[0]
    return if (hue in 70f..205f) 1f else -1f
}

internal fun rgbToHsl(r: Float, g: Float, b: Float): FloatArray {
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val lightness = (max + min) / 2f
    val saturation = if (delta == 0f) {
        0f
    } else {
        delta / (1f - abs(2f * lightness - 1f))
    }
    val hue = when {
        delta == 0f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    val normalizedHue = ((hue % 360f) + 360f) % 360f
    return floatArrayOf(normalizedHue, saturation.coerceIn(0f, 1f), lightness.coerceIn(0f, 1f))
}

private fun hslToColor(hue: Float, saturation: Float, lightness: Float, alpha: Float): Color {
    val c = (1f - abs(2f * lightness - 1f)) * saturation
    val x = c * (1f - abs((hue / 60f) % 2f - 1f))
    val m = lightness - c / 2f
    val (rPrime, gPrime, bPrime) = when {
        hue < 60f -> Triple(c, x, 0f)
        hue < 120f -> Triple(x, c, 0f)
        hue < 180f -> Triple(0f, c, x)
        hue < 240f -> Triple(0f, x, c)
        hue < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(
        red = (rPrime + m).coerceIn(0f, 1f),
        green = (gPrime + m).coerceIn(0f, 1f),
        blue = (bPrime + m).coerceIn(0f, 1f),
        alpha = alpha,
    )
}

private const val BRIDGE_HUE_SHIFT_DEGREES = 14f
private const val HIGHLIGHT_HUE_SHIFT_DEGREES = 28f
private const val OVERLAP_HUE_SHIFT_DEGREES = 22f
private const val MIN_ENERGY_SATURATION = 0.35f
