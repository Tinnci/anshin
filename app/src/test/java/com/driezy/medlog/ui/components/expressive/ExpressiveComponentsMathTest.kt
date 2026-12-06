package com.driezy.medlog.ui.components.expressive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class ExpressiveComponentsMathTest {

    @Test
    fun `equal area sizing preserves area within 0_05 percent across aspect ratios`() {
        val targetArea = 57_121f // ~239x239
        val ratios = listOf(4f / 3f, 1f, 3f / 4f)
        val sizes = ratios.map { EqualAreaAspectMath.computeSize(it, targetArea) }

        sizes.forEach { size ->
            val relError = abs(size.area - targetArea) / targetArea
            assertTrue("Expected area parity, got relError=$relError", relError < 0.0005f)
        }

        val stage = EqualAreaAspectMath.computeBoundingStageSide(ratios, targetArea)
        sizes.forEach { size ->
            assertTrue(size.width <= stage + 0.01f)
            assertTrue(size.height <= stage + 0.01f)
        }
    }

    @Test
    fun `corner contour spots are symmetric and hide point stays inside card at all radii`() {
        val dotRadius = 20f
        for (corner in listOf(0f, 4f, 12f, 20f, 32f)) {
            val (hx, hy) = CornerContourMath.computeHidePoint(cornerRadius = corner, dotRadius = dotRadius)
            assertTrue("Hide point x must be inside card: $hx", hx <= -dotRadius)
            assertTrue("Hide point y must be inside card: $hy", hy >= dotRadius)

            val spots = CornerContourMath.computeFanSpots(
                count = 4,
                spacing = 48f,
                cornerRadius = corner,
                offset = 32f,
            )
            assertEquals(4, spots.size)
            // First and last spots should be mirror-symmetric across the top-right diagonal (x = -y).
            assertEquals(spots.first().x, -spots.last().y, 0.05f)
            assertEquals(spots.first().y, -spots.last().x, 0.05f)
        }
    }

    @Test
    fun `oklch generator produces distinct in-gamut palettes and guards muddy yellows`() {
        assertTrue(OklchColorMath.guardMuddyYellow(0.45f, 85f) >= 0.62f)
        assertEquals(0.45f, OklchColorMath.guardMuddyYellow(0.45f, 240f), 0.0001f)
        assertFalse(OklchColorMath.fitsInSrgbGamut(0.95f, 0.40f, 140f))
        assertTrue(OklchColorMath.fitsInSrgbGamut(0.65f, 0.10f, 220f))

        val generator = OklchPaletteGenerator(Random(42))
        val first = generator.nextPalette(4)
        val second = generator.nextPalette(4)

        assertEquals(4, first.size)
        assertEquals(4, second.size)
        assertNotEquals(first, second)
        first.forEach { argb ->
            assertEquals(0xFF, (argb ushr 24) and 0xFF)
        }
    }
}
