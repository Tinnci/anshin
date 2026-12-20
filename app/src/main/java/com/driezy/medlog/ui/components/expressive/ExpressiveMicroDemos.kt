package com.driezy.medlog.ui.components.expressive

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.driezy.medlog.R
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.theme.MedLogMotion
import com.driezy.medlog.ui.theme.MedLogSpacing
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val STREAK_DOT_COUNT = 7
private const val CONFETTI_PARTICLE_COUNT = 8
private val AMBER_LIGHT = Color(0xFFD98218)
private val AMBER_DARK = Color(0xFFF6B756)
private val VOICE_BASE_WEIGHTS = listOf(0.38f, 0.72f, 0.96f, 0.62f, 1.0f, 0.74f, 0.42f)
private val VOICE_PHASE_OFFSETS = listOf(0f, 0.85f, 1.7f, 2.5f, 3.25f, 4.1f, 5.0f)

@Composable
private fun rememberSystemAnimationsEnabled(): Boolean = remember { ValueAnimator.areAnimatorsEnabled() }

@Composable
private fun rememberAmberCautionColor(): Color = if (isSystemInDarkTheme()) AMBER_DARK else AMBER_LIGHT

@Composable
private fun rememberLoopFloat(
    isPlaying: Boolean,
    animationsEnabled: Boolean,
    staticValue: Float,
    durationMillis: Int,
    repeatMode: RepeatMode = RepeatMode.Restart,
    label: String,
): Float = if (isPlaying && animationsEnabled) {
    val transition = rememberInfiniteTransition(label = label)
    val animated by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis, easing = LinearEasing),
            repeatMode = repeatMode,
        ),
        label = "${label}_value",
    )
    animated
} else {
    staticValue
}

/**
 * Calm, circular-rounded ECG / blood-pressure trace driven by [PathMeasure] with a breathing
 * leading dot. Suitable for health empty states and BP sync release notes.
 */
@Composable
fun BpWaveformDemo(
    modifier: Modifier = Modifier,
    isPlaying: Boolean = true,
    animationsEnabled: Boolean = rememberSystemAnimationsEnabled(),
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    val phase = rememberLoopFloat(
        isPlaying = isPlaying,
        animationsEnabled = animationsEnabled,
        staticValue = 0.84f,
        durationMillis = 2600,
        label = "bp_waveform",
    )
    val pulse = rememberLoopFloat(
        isPlaying = isPlaying,
        animationsEnabled = animationsEnabled,
        staticValue = 0.5f,
        durationMillis = 1100,
        repeatMode = RepeatMode.Reverse,
        label = "bp_dot_pulse",
    )
    val trackColor = accentColor.copy(alpha = 0.16f)
    val baselineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val fullPath = remember { Path() }
    val segmentPath = remember { Path() }
    val pathMeasure = remember { PathMeasure() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = MedLogSpacing.Medium, vertical = MedLogSpacing.Small),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val midY = size.height * 0.54f
            drawLine(
                color = baselineColor,
                start = Offset(0f, midY),
                end = Offset(size.width, midY),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
            )

            buildWaveformPath(fullPath, size, midY)
            drawPath(
                path = fullPath,
                color = trackColor,
                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            pathMeasure.setPath(fullPath, false)
            val totalLength = pathMeasure.length
            val headDistance = (totalLength * phase).coerceIn(0f, totalLength)
            segmentPath.reset()
            pathMeasure.getSegment(0f, headDistance, segmentPath, true)
            drawPath(
                path = segmentPath,
                color = accentColor,
                style = Stroke(width = 2.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            val dotPos = pathMeasure.getPosition(headDistance)
            val haloRadius = (6.5f + 4f * pulse).dp.toPx()
            drawCircle(
                color = accentColor.copy(alpha = 0.24f - 0.1f * pulse),
                radius = haloRadius,
                center = dotPos,
            )
            drawCircle(
                color = accentColor,
                radius = 3.8.dp.toPx(),
                center = dotPos,
            )
        }
    }
}

private fun buildWaveformPath(path: Path, size: Size, midY: Float) {
    path.reset()
    val w = size.width
    val amp = size.height * 0.34f
    path.moveTo(0f, midY)
    path.lineTo(w * 0.16f, midY)
    path.cubicTo(w * 0.20f, midY, w * 0.22f, midY - amp * 0.28f, w * 0.26f, midY - amp * 0.28f)
    path.cubicTo(w * 0.30f, midY - amp * 0.28f, w * 0.31f, midY, w * 0.35f, midY)
    path.lineTo(w * 0.42f, midY + amp * 0.24f)
    path.cubicTo(w * 0.45f, midY + amp * 0.24f, w * 0.47f, midY - amp, w * 0.50f, midY - amp)
    path.cubicTo(w * 0.53f, midY - amp, w * 0.55f, midY + amp * 0.48f, w * 0.58f, midY + amp * 0.48f)
    path.cubicTo(w * 0.61f, midY + amp * 0.48f, w * 0.62f, midY, w * 0.67f, midY)
    path.cubicTo(w * 0.72f, midY, w * 0.74f, midY - amp * 0.42f, w * 0.79f, midY - amp * 0.42f)
    path.cubicTo(w * 0.84f, midY - amp * 0.42f, w * 0.86f, midY, w * 0.91f, midY)
    path.lineTo(w, midY)
}

/**
 * Interactive drug-interaction radar: two medication capsules move closer while a dashed arc
 * links them. Tap to toggle between "safe / no conflict" and "check / caution".
 */
@Composable
fun InteractionRadarDemo(
    modifier: Modifier = Modifier,
    isPlaying: Boolean = true,
    animationsEnabled: Boolean = rememberSystemAnimationsEnabled(),
    initialCaution: Boolean = true,
) {
    var hasCaution by remember { mutableStateOf(initialCaution) }
    val cautionColor = rememberAmberCautionColor()
    val safeColor = MaterialTheme.colorScheme.tertiary
    val statusColor = if (hasCaution) cautionColor else safeColor
    val breathe = rememberLoopFloat(
        isPlaying = isPlaying,
        animationsEnabled = animationsEnabled,
        staticValue = 0.5f,
        durationMillis = 1900,
        repeatMode = RepeatMode.Reverse,
        label = "interaction_radar",
    )
    val gapOffset by animateDpAsState(
        targetValue = if (hasCaution) (14f - 4f * breathe).dp else (24f - 3f * breathe).dp,
        animationSpec = MedLogMotion.followSpatial(),
        label = "capsule_gap",
    )
    val arcPath = remember { Path() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = { hasCaution = !hasCaution },
            )
            .padding(horizontal = MedLogSpacing.Medium, vertical = MedLogSpacing.Tiny),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val centerX = size.width / 2f
                val startX = centerX - gapOffset.toPx() - 26.dp.toPx()
                val endX = centerX + gapOffset.toPx() + 26.dp.toPx()
                val anchorY = size.height * 0.56f
                arcPath.reset()
                arcPath.moveTo(startX, anchorY - 4.dp.toPx())
                arcPath.quadraticTo(centerX, 2.dp.toPx(), endX, anchorY - 4.dp.toPx())
                drawPath(
                    path = arcPath,
                    color = statusColor.copy(alpha = if (hasCaution) 0.85f else 0.45f),
                    style = Stroke(
                        width = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 7f)),
                    ),
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(gapOffset * 2f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CapsuleBadge(color = MaterialTheme.colorScheme.primary)
                CapsuleBadge(color = if (hasCaution) cautionColor else safeColor)
            }

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f)),
                modifier = Modifier.size(22.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    MedLogIcon(
                        icon = if (hasCaution) MedLogIcons.Warning else MedLogIcons.Check,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }

        Surface(
            shape = CircleShape,
            color = statusColor.copy(alpha = 0.14f),
        ) {
            AnimatedContent(
                targetState = hasCaution,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                label = "interaction_status_label",
            ) { caution ->
                Text(
                    text = stringResource(
                        if (caution) R.string.micro_demo_interaction_caution else R.string.micro_demo_interaction_clear,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = statusColor,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun CapsuleBadge(color: Color) {
    Surface(
        shape = CircleShape,
        color = color.copy(alpha = 0.2f),
        border = BorderStroke(1.2.dp, color.copy(alpha = 0.55f)),
        modifier = Modifier.size(width = 48.dp, height = 24.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color),
            )
            Box(
                modifier = Modifier
                    .width(16.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = 0.55f)),
            )
        }
    }
}

/**
 * Lightweight camera viewfinder micro-demo: four L-shaped rounded corners, a GPU-translated
 * soft gradient scan beam, and a subtle recognized check pill at the bottom.
 */
@Composable
fun SmartScanDemo(
    modifier: Modifier = Modifier,
    isPlaying: Boolean = true,
    animationsEnabled: Boolean = rememberSystemAnimationsEnabled(),
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    val scanPhase = rememberLoopFloat(
        isPlaying = isPlaying,
        animationsEnabled = animationsEnabled,
        staticValue = 0.52f,
        durationMillis = 2200,
        repeatMode = RepeatMode.Reverse,
        label = "smart_scan",
    )
    val badgeAlpha = if (!isPlaying || !animationsEnabled) {
        1f
    } else {
        ((scanPhase - 0.55f) / 0.35f).coerceIn(0f, 1f)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(width = 112.dp, height = 74.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.size(width = 86.dp, height = 50.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MedLogIcon(
                        icon = MedLogIcons.QrCode2,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(26.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(
                            Modifier
                                .width(32.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                        )
                        Box(
                            Modifier
                                .width(22.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                        )
                    }
                }
            }

            // GPU-only scan beam moving smoothly across the viewfinder card.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .height(18.dp)
                    .graphicsLayer {
                        translationY = (scanPhase - 0.5f) * 44.dp.toPx()
                    }
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0f),
                                accentColor.copy(alpha = 0.34f),
                                accentColor.copy(alpha = 0f),
                            ),
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .height(2.dp)
                    .graphicsLayer {
                        translationY = (scanPhase - 0.5f) * 44.dp.toPx()
                    }
                    .clip(CircleShape)
                    .background(accentColor),
            )

            Canvas(modifier = Modifier.fillMaxSize()) {
                drawViewfinderCorners(accentColor, cornerLen = 13.dp.toPx(), stroke = 2.6.dp.toPx())
            }
        }

        Surface(
            shape = CircleShape,
            color = accentColor,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .graphicsLayer {
                    alpha = badgeAlpha
                    val scale = 0.88f + 0.12f * badgeAlpha
                    scaleX = scale
                    scaleY = scale
                },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                MedLogIcon(MedLogIcons.Check, contentDescription = null, modifier = Modifier.size(11.dp))
                Text(
                    text = stringResource(R.string.micro_demo_scan_recognized),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

private fun DrawScope.drawViewfinderCorners(color: Color, cornerLen: Float, stroke: Float) {
    val w = size.width
    val h = size.height
    val inset = stroke / 2f
    val path = Path().apply {
        moveTo(inset, cornerLen)
        lineTo(inset, inset)
        lineTo(cornerLen, inset)

        moveTo(w - cornerLen, inset)
        lineTo(w - inset, inset)
        lineTo(w - inset, cornerLen)

        moveTo(inset, h - cornerLen)
        lineTo(inset, h - inset)
        lineTo(cornerLen, h - inset)

        moveTo(w - cornerLen, h - inset)
        lineTo(w - inset, h - inset)
        lineTo(w - inset, h - cornerLen)
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

/**
 * Travel timezone shift micro-demo: dashed quadratic Bézier arc between Home and Local anchor
 * dots with a moving marker dot and subtle ticking clock badges.
 */
@Composable
fun TravelTimezoneDemo(
    modifier: Modifier = Modifier,
    isPlaying: Boolean = true,
    animationsEnabled: Boolean = rememberSystemAnimationsEnabled(),
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    val t = rememberLoopFloat(
        isPlaying = isPlaying,
        animationsEnabled = animationsEnabled,
        staticValue = 0.62f,
        durationMillis = 3200,
        repeatMode = RepeatMode.Reverse,
        label = "travel_timezone",
    )
    val arcPath = remember { Path() }
    val pathMeasure = remember { PathMeasure() }
    val localHour = if (t >= 0.5f) "14:00" else "08:00"
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val surfaceColor = MaterialTheme.colorScheme.surface

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = MedLogSpacing.Large, vertical = MedLogSpacing.Tiny),
        verticalArrangement = Arrangement.Center,
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(38.dp)) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val start = Offset(18.dp.toPx(), size.height - 6.dp.toPx())
                val end = Offset(size.width - 18.dp.toPx(), size.height - 6.dp.toPx())
                val control = Offset(size.width / 2f, -6.dp.toPx())
                arcPath.reset()
                arcPath.moveTo(start.x, start.y)
                arcPath.quadraticTo(control.x, control.y, end.x, end.y)
                drawPath(
                    path = arcPath,
                    color = lineColor.copy(alpha = 0.75f),
                    style = Stroke(
                        width = 1.8.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                    ),
                )
                drawCircle(color = accentColor.copy(alpha = 0.45f), radius = 4.dp.toPx(), center = start)
                drawCircle(color = accentColor, radius = 4.dp.toPx(), center = end)

                pathMeasure.setPath(arcPath, false)
                val marker = pathMeasure.getPosition((pathMeasure.length * t).coerceIn(0f, pathMeasure.length))
                drawCircle(color = accentColor.copy(alpha = 0.2f), radius = 8.dp.toPx(), center = marker)
                drawCircle(color = accentColor, radius = 4.2.dp.toPx(), center = marker)
                drawCircle(color = surfaceColor, radius = 1.8.dp.toPx(), center = marker)
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimezoneMiniBadge(label = stringResource(R.string.micro_demo_travel_home), time = "08:00")
            MedLogIcon(
                icon = MedLogIcons.FlightTakeoff,
                contentDescription = null,
                tint = accentColor.copy(alpha = 0.75f),
                modifier = Modifier.size(16.dp),
            )
            TimezoneMiniBadge(
                label = stringResource(R.string.micro_demo_travel_local),
                time = localHour,
                highlight = t >= 0.5f,
            )
        }
    }
}

@Composable
private fun TimezoneMiniBadge(label: String, time: String, highlight: Boolean = false) {
    val bg = if (highlight) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
    } else {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
    }
    val fg = if (highlight) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Surface(shape = RoundedCornerShape(10.dp), color = bg) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MedLogIcon(MedLogIcons.AccessTime, contentDescription = null, tint = fg, modifier = Modifier.size(12.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = fg.copy(alpha = 0.78f),
                maxLines = 1,
            )
            AnimatedContent(
                targetState = time,
                transitionSpec = {
                    (fadeIn(tween(180)) + slideInVertically { it / 2 }) togetherWith
                        (fadeOut(tween(150)) + slideOutVertically { -it / 2 })
                },
                label = "tz_time_tick",
            ) { current ->
                Text(
                    text = current,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = fg,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Battery-friendly one-shot streak celebration: 7 day dots light up sequentially, followed by
 * a restrained outer ring and 8 radial geometric confetti particles fading out in ~650 ms.
 * Tapping replays the burst.
 */
@Composable
fun StreakCelebrationDemo(
    modifier: Modifier = Modifier,
    isPlaying: Boolean = true,
    animationsEnabled: Boolean = rememberSystemAnimationsEnabled(),
    compact: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    secondaryColor: Color = MaterialTheme.colorScheme.tertiary,
) {
    var replayKey by remember { mutableIntStateOf(0) }
    val sequence = remember { Animatable(if (animationsEnabled) 0f else 1f) }
    val burst = remember { Animatable(0f) }

    LaunchedEffect(isPlaying, animationsEnabled, replayKey) {
        if (!animationsEnabled) {
            sequence.snapTo(1f)
            burst.snapTo(0f)
            return@LaunchedEffect
        }
        if (!isPlaying) return@LaunchedEffect
        sequence.snapTo(0f)
        burst.snapTo(0f)
        sequence.animateTo(1f, tween(durationMillis = 560, easing = FastOutSlowInEasing))
        burst.animateTo(1f, tween(durationMillis = 650, easing = FastOutSlowInEasing))
        delay(120)
    }

    val dotSize = if (compact) 8.dp else 12.dp
    val badgeSize = if (compact) 28.dp else 44.dp
    val horizontalGap = if (compact) 6.dp else 8.dp

    Row(
        modifier = modifier
            .then(if (compact) Modifier else Modifier.fillMaxSize())
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = { if (animationsEnabled) replayKey++ },
            ),
        horizontalArrangement = Arrangement.spacedBy(horizontalGap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(STREAK_DOT_COUNT - 1) { index ->
            val threshold = (index + 1).toFloat() / STREAK_DOT_COUNT
            val lit = ((sequence.value - (threshold - 0.14f)) / 0.14f).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .size(dotSize)
                    .graphicsLayer {
                        val s = 0.72f + 0.28f * lit
                        scaleX = s
                        scaleY = s
                    }
                    .clip(CircleShape)
                    .background(
                        if (lit > 0.2f) {
                            accentColor.copy(alpha = 0.3f + 0.7f * lit)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                        },
                    ),
            )
        }

        Box(
            modifier = Modifier.size(badgeSize),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val p = burst.value
                if (p > 0f && p < 1f) {
                    val alpha = (1f - p) * 0.85f
                    val ringRadius = size.minDimension * (0.42f + 0.34f * p)
                    drawCircle(
                        color = secondaryColor.copy(alpha = alpha * 0.7f),
                        radius = ringRadius,
                        style = Stroke(width = (2.4f * (1f - p * 0.6f)).dp.toPx()),
                    )
                    drawConfettiBurst(p, alpha, accentColor, secondaryColor)
                }
            }
            val finalLit = ((sequence.value - 0.82f) / 0.18f).coerceIn(0f, 1f)
            Surface(
                shape = CircleShape,
                color = secondaryColor.copy(alpha = 0.25f + 0.75f * finalLit),
                contentColor = MaterialTheme.colorScheme.onTertiary,
                modifier = Modifier
                    .size(if (compact) 18.dp else 28.dp)
                    .graphicsLayer {
                        val pop = 0.75f + 0.25f * finalLit + (sin(burst.value * PI).toFloat() * 0.14f)
                        scaleX = pop
                        scaleY = pop
                    },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    MedLogIcon(
                        icon = MedLogIcons.Check,
                        contentDescription = null,
                        modifier = Modifier.size(if (compact) 11.dp else 16.dp),
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawConfettiBurst(progress: Float, alpha: Float, primary: Color, secondary: Color) {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val maxDist = size.minDimension * 0.72f
    val radius = size.minDimension * 0.30f + maxDist * progress * 0.55f
    repeat(CONFETTI_PARTICLE_COUNT) { idx ->
        val angleRad = (idx * 360f / CONFETTI_PARTICLE_COUNT - 90f) * PI / 180.0
        val x = cx + cos(angleRad).toFloat() * radius
        val y = cy + sin(angleRad).toFloat() * radius
        val color = if (idx % 2 == 0) primary.copy(alpha = alpha) else secondary.copy(alpha = alpha)
        if (idx % 2 == 0) {
            drawCircle(color = color, radius = 2.3.dp.toPx(), center = Offset(x, y))
        } else {
            rotate(degrees = (idx * 45f), pivot = Offset(x, y)) {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x - 1.5.dp.toPx(), y - 3.dp.toPx()),
                    size = Size(3.dp.toPx(), 6.dp.toPx()),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                )
            }
        }
    }
}

/**
 * Calm voice-input waveform: 7 rounded bars pulsing smoothly out of phase using GPU-only
 * `scaleY` transforms paired with a compact mic badge.
 */
@Composable
fun VoiceWaveDemo(
    modifier: Modifier = Modifier,
    isPlaying: Boolean = true,
    animationsEnabled: Boolean = rememberSystemAnimationsEnabled(),
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    val cycle = rememberLoopFloat(
        isPlaying = isPlaying,
        animationsEnabled = animationsEnabled,
        staticValue = 0.25f,
        durationMillis = 1500,
        label = "voice_wave",
    )
    Row(
        modifier = modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = CircleShape,
            color = accentColor.copy(alpha = 0.16f),
            modifier = Modifier.size(34.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                MedLogIcon(
                    icon = MedLogIcons.Mic,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(40.dp),
        ) {
            VOICE_BASE_WEIGHTS.forEachIndexed { idx, baseWeight ->
                val wave = if (isPlaying && animationsEnabled) {
                    val angle = cycle * 2.0 * PI + VOICE_PHASE_OFFSETS[idx]
                    (0.32f + 0.68f * ((sin(angle) + 1.0) / 2.0).toFloat()) * baseWeight
                } else {
                    baseWeight * 0.78f
                }
                Box(
                    modifier = Modifier
                        .width(5.dp)
                        .height(36.dp)
                        .graphicsLayer { scaleY = wave.coerceIn(0.2f, 1f) }
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.45f + 0.5f * baseWeight)),
                )
            }
        }
    }
}

/**
 * Interactive-feeling swipe gesture demo: a mini medication card gently slides right to reveal
 * a check action, returns, nudges left to reveal undo, and settles with a subtle touch dot.
 */
@Composable
fun SwipeGestureDemo(
    modifier: Modifier = Modifier,
    isPlaying: Boolean = true,
    animationsEnabled: Boolean = rememberSystemAnimationsEnabled(),
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    val shift = remember { Animatable(if (animationsEnabled) 0f else 0.42f) }
    val touchAlpha = remember { Animatable(0f) }

    LaunchedEffect(isPlaying, animationsEnabled) {
        if (!animationsEnabled) {
            shift.snapTo(0.42f)
            touchAlpha.snapTo(0.65f)
            return@LaunchedEffect
        }
        if (!isPlaying) {
            shift.snapTo(0f)
            touchAlpha.snapTo(0f)
            return@LaunchedEffect
        }
        while (true) {
            touchAlpha.animateTo(0.75f, tween(220))
            shift.animateTo(1f, tween(620, easing = FastOutSlowInEasing))
            delay(360)
            shift.animateTo(0f, tween(520, easing = FastOutSlowInEasing))
            touchAlpha.animateTo(0f, tween(200))
            delay(280)
            touchAlpha.animateTo(0.75f, tween(220))
            shift.animateTo(-0.75f, tween(540, easing = FastOutSlowInEasing))
            delay(320)
            shift.animateTo(0f, tween(520, easing = FastOutSlowInEasing))
            touchAlpha.animateTo(0f, tween(200))
            delay(500)
        }
    }

    val safeColor = MaterialTheme.colorScheme.tertiary
    val undoBg = MaterialTheme.colorScheme.secondaryContainer
    val undoFg = MaterialTheme.colorScheme.onSecondaryContainer

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = MedLogSpacing.Large),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(14.dp)),
        ) {
            // Revealed check/undo backing.
            val showingCheck = shift.value >= 0f
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (showingCheck) safeColor.copy(alpha = 0.22f) else undoBg.copy(alpha = 0.8f))
                    .padding(horizontal = MedLogSpacing.Medium),
                horizontalArrangement = if (showingCheck) Arrangement.Start else Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MedLogIcon(
                    icon = if (showingCheck) MedLogIcons.CheckCircle else MedLogIcons.Undo,
                    contentDescription = null,
                    tint = if (showingCheck) safeColor else undoFg,
                    modifier = Modifier.size(18.dp),
                )
            }

            // Sliding mini medication card.
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = shift.value * 44.dp.toPx()
                    },
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = MedLogSpacing.Medium),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = accentColor.copy(alpha = 0.14f),
                        modifier = Modifier.size(28.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            MedLogIcon(
                                icon = MedLogIcons.Medication,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.micro_demo_medication_sample),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Box(
                            modifier = Modifier
                                .width(56.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                        )
                    }
                }
            }

            // Subtle touch indicator dot riding along the card.
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 26.dp)
                    .size(14.dp)
                    .graphicsLayer {
                        translationX = shift.value * 44.dp.toPx()
                        alpha = touchAlpha.value
                    }
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.3f)),
            )
        }
    }
}
