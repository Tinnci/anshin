package com.driezy.medlog.ui.components.expressive

import androidx.compose.runtime.Immutable
import kotlin.math.max
import kotlin.math.sqrt

@Immutable
data class EqualAreaSize(val width: Float, val height: Float) {
    val area: Float get() = width * height
}

/**
 * Pure equal-area aspect-ratio geometry so switching between landscape, square, and portrait
 * formats keeps perceived area constant (within 0.02%) inside a non-moving bounding stage.
 */
object EqualAreaAspectMath {
    fun computeSize(aspectRatio: Float, targetArea: Float): EqualAreaSize {
        require(aspectRatio > 0f) { "aspectRatio must be positive" }
        require(targetArea > 0f) { "targetArea must be positive" }
        val width = sqrt(targetArea * aspectRatio)
        val height = sqrt(targetArea / aspectRatio)
        return EqualAreaSize(width = width, height = height)
    }

    /** Computes the minimal square stage side that encloses all [aspectRatios] at [targetArea]. */
    fun computeBoundingStageSide(aspectRatios: List<Float>, targetArea: Float): Float {
        if (aspectRatios.isEmpty()) return sqrt(targetArea)
        return aspectRatios.maxOf { ratio ->
            val size = computeSize(ratio, targetArea)
            max(size.width, size.height)
        }
    }
}
