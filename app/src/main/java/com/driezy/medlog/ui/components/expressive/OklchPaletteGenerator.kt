package com.driezy.medlog.ui.components.expressive

import androidx.compose.runtime.Immutable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

@Immutable
data class OklchColor(val l: Float, val c: Float, val h: Float)

enum class OklchPaletteMood {
    RAMP,
    SPREAD,
    PAIR,
    TRIAD,
    ACCENT,
}

/**
 * Pure Kotlin OKLCH → sRGB color math (Björn Ottosson's matrices) with gamut-preserving
 * chroma pullback and yellow-muddy protection. Zero Android dependencies for fast JVM testing.
 */
object OklchColorMath {
    private const val EPSILON = 0.0005f
    private const val CHROMA_STEP = 0.004f
    private const val MIN_CHROMA = 0.01f
    private const val YELLOW_MIN_L = 0.62f

    fun wrapHue(hue: Float): Float = ((hue % 360f) + 360f) % 360f

    fun guardMuddyYellow(l: Float, hue: Float): Float {
        val h = wrapHue(hue)
        return if (h in 60f..120f && l < YELLOW_MIN_L) {
            YELLOW_MIN_L + (YELLOW_MIN_L - l) * 0.2f
        } else {
            l
        }
    }

    fun fitsInSrgbGamut(l: Float, c: Float, h: Float): Boolean {
        val (r, g, b) = oklchToLinearRgb(l, c, h)
        return r in -EPSILON..(1f + EPSILON) &&
            g in -EPSILON..(1f + EPSILON) &&
            b in -EPSILON..(1f + EPSILON)
    }

    /** Pulls chroma back only as far as sRGB gamut requires, preserving hue and lightness. */
    fun toVividArgb(l: Float, c: Float, h: Float): Int {
        var chroma = c
        while (chroma > MIN_CHROMA && !fitsInSrgbGamut(l, chroma, h)) {
            chroma -= CHROMA_STEP
        }
        return toArgb(l, chroma.coerceAtLeast(0f), h)
    }

    fun toArgb(l: Float, c: Float, h: Float): Int {
        val (lr, lg, lb) = oklchToLinearRgb(l, c, h)
        val r = linearToSrgbByte(lr)
        val g = linearToSrgbByte(lg)
        val b = linearToSrgbByte(lb)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun oklchToLinearRgb(l: Float, c: Float, h: Float): Triple<Float, Float, Float> {
        val rad = h * (PI.toFloat() / 180f)
        val a = c * cos(rad)
        val b = c * sin(rad)
        val lPrime = l + 0.39633777f * a + 0.21580376f * b
        val mPrime = l - 0.10556135f * a - 0.06385417f * b
        val sPrime = l - 0.08948418f * a - 1.2914855f * b
        val l3 = lPrime * lPrime * lPrime
        val m3 = mPrime * mPrime * mPrime
        val s3 = sPrime * sPrime * sPrime
        val r = 4.0767417f * l3 - 3.3077116f * m3 + 0.23096994f * s3
        val g = -1.268438f * l3 + 2.6097574f * m3 - 0.34131938f * s3
        val bl = -0.0041960863f * l3 - 0.7034186f * m3 + 1.7076147f * s3
        return Triple(r, g, bl)
    }

    private fun linearToSrgbByte(v: Float): Int {
        val gamma = if (v <= 0.0031308f) {
            12.92f * v
        } else {
            1.055f * abs(v).toDouble().pow(1.0 / 2.4).toFloat() - 0.055f
        }
        return (gamma.coerceIn(0f, 1f) * 255f).roundToInt()
    }
}

/**
 * Generates perceptually uniform OKLCH palettes across five distinct moods, advancing base hue
 * by at least 60° and avoiding consecutive mood repeats.
 */
class OklchPaletteGenerator(private val random: Random = Random.Default) {
    private var lastBaseHue: Float = random.nextFloat() * 360f
    private var lastMood: OklchPaletteMood? = null

    fun nextPalette(count: Int = 4): List<Int> {
        val n = count.coerceIn(3, 5)
        val base = OklchColorMath.wrapHue(lastBaseHue + randomRange(60f, 300f))
        lastBaseHue = base

        val moodPool = OklchPaletteMood.entries.filter { it != lastMood }
        val mood = moodPool[random.nextInt(moodPool.size)]
        lastMood = mood
        val dir = if (random.nextBoolean()) 1f else -1f

        val raw = List(n) { i -> sampleColor(i, n, mood, base, dir) }
            .sortedByDescending { it.l }
            .map { color ->
                val wrappedHue = OklchColorMath.wrapHue(color.h)
                val safeL = OklchColorMath.guardMuddyYellow(color.l, wrappedHue)
                OklchColor(safeL, color.c, wrappedHue)
            }
        return raw.map { OklchColorMath.toVividArgb(it.l, it.c, it.h) }
    }

    private fun sampleColor(index: Int, total: Int, mood: OklchPaletteMood, base: Float, dir: Float): OklchColor {
        val p = if (total == 1) 0f else index.toFloat() / (total - 1).toFloat()
        return when (mood) {
            OklchPaletteMood.RAMP -> {
                val step = randomRange(14f, 26f) * dir
                OklchColor(
                    l = 0.90f - p * 0.48f,
                    c = 0.12f + sin(p * PI.toFloat()) * 0.12f,
                    h = base + index * step,
                )
            }
            OklchPaletteMood.SPREAD -> OklchColor(
                l = randomRange(0.66f, 0.80f),
                c = 0.24f,
                h = base + index * randomRange(40f, 70f) * dir,
            )
            OklchPaletteMood.PAIR -> {
                val opposite = index % 2 == 1
                val deep = index >= total / 2
                OklchColor(
                    l = if (deep) randomRange(0.46f, 0.56f) else randomRange(0.80f, 0.88f),
                    c = 0.22f,
                    h = base + if (opposite) randomRange(160f, 190f) else 0f,
                )
            }
            OklchPaletteMood.TRIAD -> OklchColor(
                l = randomRange(0.58f, 0.82f),
                c = 0.22f,
                h = base + (index % 3) * 120f * dir + randomRange(-8f, 8f),
            )
            OklchPaletteMood.ACCENT -> {
                val deep = index == total - 1
                if (deep) {
                    OklchColor(l = 0.52f, c = 0.26f, h = base + 180f * dir)
                } else {
                    OklchColor(l = randomRange(0.80f, 0.87f), c = 0.18f, h = base + index * 18f * dir)
                }
            }
        }
    }

    private fun randomRange(min: Float, max: Float): Float = min + random.nextFloat() * (max - min)
}
