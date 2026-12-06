package com.driezy.medlog.ui.components.expressive

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.driezy.medlog.R
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.theme.MedLogMotion
import com.driezy.medlog.ui.theme.MedLogSpacing
import com.driezy.medlog.ui.util.MedLogHapticEffect
import com.driezy.medlog.ui.util.rememberMedLogHaptics

private const val TOUR_STEP_COUNT = 4

/**
 * Non-blocking, interactive 4-step guided feature tour using Anshin's own expressive components
 * so users *feel* the core interactions (tactile check-off, equal-area widgets, BLE pulse,
 * and OKLCH liquid palettes) rather than reading static walls of text.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuidedTourSheet(onDismiss: () -> Unit) {
    val performHaptic = rememberMedLogHaptics()
    var step by rememberSaveable { mutableIntStateOf(0) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MedLogSpacing.Large)
                .padding(bottom = MedLogSpacing.Large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Medium),
        ) {
            TourStepProgressDots(currentStep = step, totalSteps = TOUR_STEP_COUNT)

            val enterSpec = MedLogMotion.followEffects<Float>()
            val exitSpec = MedLogMotion.leadEffects<Float>()
            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    fadeIn(enterSpec) togetherWith fadeOut(exitSpec)
                },
                label = "guided_tour_step",
            ) { currentStep ->
                TourStepBody(step = currentStep)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        performHaptic(MedLogHapticEffect.TOGGLE)
                        onDismiss()
                    },
                ) {
                    Text(stringResource(R.string.guided_tour_skip))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(MedLogSpacing.Small)) {
                    if (step > 0) {
                        TextButton(
                            onClick = {
                                performHaptic(MedLogHapticEffect.TOGGLE)
                                step -= 1
                            },
                        ) {
                            Text(stringResource(R.string.guided_tour_back))
                        }
                    }
                    FilledTonalButton(
                        onClick = {
                            if (step < TOUR_STEP_COUNT - 1) {
                                performHaptic(MedLogHapticEffect.TOGGLE)
                                step += 1
                            } else {
                                performHaptic(MedLogHapticEffect.CONFIRM)
                                onDismiss()
                            }
                        },
                    ) {
                        Text(
                            stringResource(
                                if (step < TOUR_STEP_COUNT - 1) {
                                    R.string.guided_tour_next
                                } else {
                                    R.string.guided_tour_done
                                },
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TourStepProgressDots(currentStep: Int, totalSteps: Int) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(totalSteps) { index ->
            val active = index == currentStep
            val width by animateFloatAsState(
                targetValue = if (active) 24f else 8f,
                animationSpec = MedLogMotion.leadSpatial(),
                label = "tour_dot_width",
            )
            Box(
                modifier = Modifier
                    .width(width.dp)
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(
                        if (active) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                    ),
            )
        }
    }
}

@Composable
private fun TourStepBody(step: Int) {
    val (titleRes, bodyRes) = when (step) {
        0 -> R.string.guided_tour_step1_title to R.string.guided_tour_step1_body
        1 -> R.string.guided_tour_step2_title to R.string.guided_tour_step2_body
        2 -> R.string.guided_tour_step3_title to R.string.guided_tour_step3_body
        else -> R.string.guided_tour_step4_title to R.string.guided_tour_step4_body
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Medium),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp),
            contentAlignment = Alignment.Center,
        ) {
            when (step) {
                0 -> TourDoseDemo()
                1 -> TourWidgetDemo()
                2 -> TourBlePulseDemo()
                else -> TourPaletteDemo()
            }
        }
        Text(
            text = stringResource(titleRes),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(bodyRes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun TourDoseDemo() {
    val performHaptic = rememberMedLogHaptics()
    var taken by remember { mutableStateOf(false) }
    val progress by animateFloatAsState(
        targetValue = if (taken) 1f else 0.5f,
        animationSpec = MedLogMotion.breatheSpatial(),
        label = "tour_dose_progress",
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                performHaptic(MedLogHapticEffect.CONFIRM)
                taken = !taken
            },
        shape = RoundedCornerShape(20.dp),
        color = if (taken) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
    ) {
        Column(
            modifier = Modifier.padding(MedLogSpacing.Large),
            verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.guided_tour_demo_med_name),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                MedLogIcon(
                    icon = if (taken) MedLogIcons.CheckCircle else MedLogIcons.Schedule,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = stringResource(
                    if (taken) R.string.guided_tour_demo_taken else R.string.guided_tour_demo_tap_hint,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TourWidgetDemo() {
    val ratios = remember { listOf("4×2" to (4f / 3f), "2×2" to 1f) }
    var selected by remember { mutableStateOf("4×2") }
    val ratio = ratios.firstOrNull { it.first == selected }?.second ?: 1f

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
    ) {
        EqualAreaAspectFrame(
            aspectRatio = ratio,
            targetAreaDpSquared = 10_000f,
            stageSize = 120.dp,
            cornerRadius = 18.dp,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(selected, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Text("3 / 4", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
        }
        SlidingThumbSegmentedControl(
            options = ratios.map { it.first },
            selected = selected,
            onSelect = { selected = it },
            modifier = Modifier.width(160.dp),
            height = 34.dp,
        ) { label, _ ->
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun TourBlePulseDemo() {
    val transition = rememberInfiniteTransition(label = "ble_pulse")
    val ringScale by transition.animateFloat(
        initialValue = 1f,
        targetValue = 1.65f,
        animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Restart),
        label = "ble_ring_scale",
    )
    val ringAlpha by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Restart),
        label = "ble_ring_alpha",
    )

    Box(contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .graphicsLayer {
                    scaleX = ringScale
                    scaleY = ringScale
                    alpha = ringAlpha
                }
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
        )
        Surface(
            modifier = Modifier.size(72.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                MedLogIcon(
                    icon = MedLogIcons.Favorite,
                    contentDescription = null,
                    modifier = Modifier.size(30.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun TourPaletteDemo() {
    val generator = remember { OklchPaletteGenerator() }
    var colors by remember { mutableStateOf(generator.nextPalette(4).map { Color(it) }) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
    ) {
        LiquidPaletteBar(
            colors = colors,
            onRefresh = { colors = generator.nextPalette(4).map { Color(it) } },
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.guided_tour_demo_palette_hint),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
