package com.driezy.medlog.ui.components.expressive

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.util.MedLogHapticEffect
import com.driezy.medlog.ui.util.rememberMedLogHaptics
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

private const val SWAP_PEAK = 0.4f
private const val GOO_HEAT_DP = 5f
private const val GOO_ALPHA_CONTRAST = 26f
private const val MORPH_DURATION_MS = 680

/**
 * Two-pill liquid-morphing color palette bar:
 * - Swatches contract simultaneously into circles, swap color at peak contraction ([SWAP_PEAK])
 *   so no muddy intermediate crossfade ever appears, and spring back past rest with a pill beat.
 * - On Android 13+ (API 33+), a GPU [RenderEffect] blur + alpha-contrast matrix bridges swatch
 *   seams only while moving (`heat == 0` at rest for razor-sharp edges and zero resting cost).
 */
@Composable
fun LiquidPaletteBar(
    colors: List<Color>,
    modifier: Modifier = Modifier,
    barHeight: Dp = 52.dp,
    swatchCorner: Dp = 14.dp,
    slabPadding: Dp = 8.dp,
    seamGap: Dp = 4.dp,
    refreshContentDescription: String? = null,
    onRefresh: (() -> Unit)? = null,
) {
    if (colors.isEmpty()) return
    val performHaptic = rememberMedLogHaptics()
    val progress = remember { Animatable(0f) }
    var displayedColors by remember { mutableStateOf(colors) }
    var pendingColors by remember { mutableStateOf<List<Color>?>(null) }
    var spinCount by remember { mutableIntStateOf(0) }

    LaunchedEffect(colors) {
        if (colors != displayedColors) {
            pendingColors = colors
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = MORPH_DURATION_MS, easing = LinearEasing),
            )
            displayedColors = colors
            pendingColors = null
            progress.snapTo(0f)
        }
    }

    val spinDegrees by animateFloatAsState(
        targetValue = spinCount * 180f,
        label = "palette_refresh_spin",
    )

    val t = progress.value
    val rawSwell = swellOf(t)
    val beatScale = 1f - 0.035f * rawSwell
    val r = swatchCorner.coerceIn(0.dp, barHeight / 2)
    val slabRadius = r + slabPadding * min(1f, r.value / 14f)

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Color palette pill
        Surface(
            modifier = Modifier
                .weight(1f)
                .graphicsLayer {
                    scaleX = beatScale
                    scaleY = beatScale
                },
            shape = RoundedCornerShape(slabRadius),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
        ) {
            LiquidSwatchStrip(
                displayedColors = displayedColors,
                pendingColors = pendingColors,
                progress = t,
                barHeight = barHeight,
                swatchCorner = r,
                seamGap = seamGap,
                modifier = Modifier.padding(slabPadding),
            )
        }

        // Companion refresh key pill (separate object, shared corner & padding)
        if (onRefresh != null) {
            Surface(
                shape = RoundedCornerShape(slabRadius),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
            ) {
                Box(
                    modifier = Modifier
                        .padding(slabPadding)
                        .width(36.dp)
                        .height(barHeight)
                        .clip(RoundedCornerShape(r))
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .semantics {
                            if (refreshContentDescription != null) {
                                contentDescription = refreshContentDescription
                            }
                        }
                        .clickable(role = Role.Button) {
                            performHaptic(MedLogHapticEffect.CONFIRM)
                            spinCount += 1
                            onRefresh()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    MedLogIcon(
                        icon = MedLogIcons.Refresh,
                        contentDescription = null,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer { rotationZ = spinDegrees },
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiquidSwatchStrip(
    displayedColors: List<Color>,
    pendingColors: List<Color>?,
    progress: Float,
    barHeight: Dp,
    swatchCorner: Dp,
    seamGap: Dp,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val heatPx = with(density) { (sin(PI.toFloat() * progress.coerceIn(0f, 1f)) * GOO_HEAT_DP).dp.toPx() }
    val d = swellOf(progress).coerceAtLeast(0f)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeight)
            .graphicsLayer {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && heatPx > 0.25f) {
                    renderEffect = createLiquidGooEffect(heatPx)?.asComposeRenderEffect()
                }
            },
    ) {
        val count = displayedColors.size
        val segWidth = (maxWidth - seamGap * (count - 1)) / count
        val step = segWidth + seamGap

        displayedColors.forEachIndexed { index, current ->
            val shown = if (pendingColors != null && progress >= SWAP_PEAK && index < pendingColors.size) {
                pendingColors[index]
            } else {
                current
            }
            val side = lerpDp(segWidth, barHeight * 0.66f, d)
            val height = lerpDp(barHeight, barHeight * 0.66f, d)
            val corner = lerpDp(swatchCorner, height / 2, d)
            val xOffset = step * index + (segWidth - side) / 2
            val yOffset = (barHeight - height) / 2

            Box(
                modifier = Modifier
                    .size(width = side, height = height)
                    .graphicsLayer {
                        translationX = xOffset.toPx()
                        translationY = yOffset.toPx()
                    }
                    .clip(RoundedCornerShape(corner))
                    .background(shown),
            )
        }
    }
}

private fun createLiquidGooEffect(blurPx: Float): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val blur = RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
    val matrix = ColorMatrix(
        floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, GOO_ALPHA_CONTRAST, -(GOO_ALPHA_CONTRAST / 2f) * 255f,
        ),
    )
    val contrast = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix))
    return RenderEffect.createChainEffect(contrast, blur)
}

private fun backOut(k: Float): Float {
    val c = 1.7f
    val u = k - 1f
    return 1f + (c + 1f) * u * u * u + c * u * u
}

private fun swellOf(t: Float): Float = when {
    t <= 0f -> 0f
    t < SWAP_PEAK -> {
        val rem = 1f - t / SWAP_PEAK
        1f - rem * rem * rem
    }
    else -> 1f - backOut((t - SWAP_PEAK) / (1f - SWAP_PEAK))
}

private fun lerpDp(start: Dp, end: Dp, fraction: Float): Dp = start + (end - start) * fraction
