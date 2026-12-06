package com.driezy.medlog.ui.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * Anshin ("Warm Clinical Calm / 安心") motion token facade over Material 3 Expressive springs.
 *
 * Three named tempos express physical causality:
 * - [leadSpatial]: controls, sliding thumbs, handles (arrives first = cause).
 * - [followSpatial]: cards, morphing frames, dose check-offs (responds smoothly = effect).
 * - [breatheSpatial]: daily progress arcs, day completion settles (calm, unhurried).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
object MedLogMotion {
    @Composable
    fun <T> leadSpatial(): FiniteAnimationSpec<T> = MaterialTheme.motionScheme.fastSpatialSpec()

    @Composable
    fun <T> followSpatial(): FiniteAnimationSpec<T> = MaterialTheme.motionScheme.defaultSpatialSpec()

    @Composable
    fun <T> breatheSpatial(): FiniteAnimationSpec<T> = MaterialTheme.motionScheme.slowSpatialSpec()

    @Composable
    fun <T> leadEffects(): FiniteAnimationSpec<T> = MaterialTheme.motionScheme.fastEffectsSpec()

    @Composable
    fun <T> followEffects(): FiniteAnimationSpec<T> = MaterialTheme.motionScheme.defaultEffectsSpec()
}

/**
 * Concentric corner-radius solver: keeps nested surfaces parallel when rounded and smoothly
 * fades the offset to zero as [innerRadius] approaches sharp corners.
 */
object MedLogConcentricShape {
    fun outerRadius(innerRadius: Dp, padding: Dp, fadeThreshold: Dp = 14.dp): Dp {
        val threshold = fadeThreshold.value.coerceAtLeast(1f)
        val factor = min(1f, innerRadius.value.coerceAtLeast(0f) / threshold)
        return innerRadius + padding * factor
    }

    fun shape(radius: Dp): RoundedCornerShape = RoundedCornerShape(radius.coerceAtLeast(0.dp))
}

/**
 * Subtle, low-glare time-of-day ambient tints (dawn, daylight, amber dusk, calm night)
 * designed to evoke time-of-day gently without compromising contrast.
 */
object MedLogAmbientTint {
    private const val DAWN_START = 5
    private const val DAY_START = 11
    private const val DUSK_START = 17
    private const val NIGHT_START = 21

    fun forHour(hour: Int, darkTheme: Boolean): Color {
        val h = ((hour % 24) + 24) % 24
        return when {
            h in DAWN_START until DAY_START -> if (darkTheme) Color(0x18F4A261) else Color(0x14F4A261)
            h in DAY_START until DUSK_START -> if (darkTheme) Color(0x144EA8DE) else Color(0x104EA8DE)
            h in DUSK_START until NIGHT_START -> if (darkTheme) Color(0x1AE76F51) else Color(0x14E76F51)
            else -> if (darkTheme) Color(0x1C5E60CE) else Color(0x125E60CE)
        }
    }
}
