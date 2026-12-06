package com.driezy.medlog.ui.components.expressive

import androidx.compose.runtime.Immutable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

@Immutable
data class ContourPoint(val x: Float, val y: Float, val nx: Float, val ny: Float)

/**
 * Pure geometry for a corner-anchored fan whose buttons ride an offset contour concentric with
 * the card's own rounded corner, and fold to a point provably hidden behind the card at any radius.
 */
object CornerContourMath {
    private val SQRT2 = sqrt(2f)

    /**
     * Evaluates a point along the card's top-right offset contour parameterized by arc length [s]
     * measured from the top-edge tangent point (`0..arcLen` is the corner arc; `< 0` is top edge;
     * `> arcLen` is right edge). Origin `(0, 0)` is the card's top-right corner.
     */
    fun ride(s: Float, cornerRadius: Float, offset: Float): ContourPoint {
        val arc = max(0.001f, cornerRadius + offset)
        val arcLen = arc * (PI.toFloat() / 2f)
        return when {
            s <= 0f -> ContourPoint(x = -cornerRadius + s, y = -offset, nx = 0f, ny = -1f)
            s >= arcLen -> ContourPoint(x = offset, y = cornerRadius + (s - arcLen), nx = 1f, ny = 0f)
            else -> {
                val theta = (PI.toFloat() / 2f) - s / arc
                ContourPoint(
                    x = -cornerRadius + arc * cos(theta),
                    y = cornerRadius - arc * sin(theta),
                    nx = cos(theta),
                    ny = -sin(theta),
                )
            }
        }
    }

    /** Computes [count] symmetrical button centers along the offset contour centered on the 45° diagonal. */
    fun computeFanSpots(count: Int, spacing: Float, cornerRadius: Float, offset: Float): List<ContourPoint> {
        if (count <= 0) return emptyList()
        val midArc = (cornerRadius + offset) * (PI.toFloat() / 4f)
        return List(count) { i ->
            val s = midArc + (i - (count - 1) / 2f) * spacing
            ride(s = s, cornerRadius = cornerRadius, offset = offset)
        }
    }

    /**
     * Returns `(x, y)` relative to the top-right corner where a disc of radius [dotRadius] is
     * guaranteed to sit completely inside the card with at least [margin] clearance.
     */
    fun computeHidePoint(cornerRadius: Float, dotRadius: Float, margin: Float = 2f): Pair<Float, Float> {
        val diagDist = if (cornerRadius >= dotRadius + margin) {
            cornerRadius * SQRT2
        } else {
            max(dotRadius * SQRT2 + margin, cornerRadius * SQRT2 + cornerRadius + margin)
        }
        val inset = diagDist / SQRT2
        return -inset to inset
    }
}
