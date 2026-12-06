package com.driezy.medlog.ui.components.expressive

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.util.MedLogHapticEffect
import com.driezy.medlog.ui.util.rememberMedLogHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Immutable
data class CornerFanAction(val id: String, val label: String, val icon: Int, val onClick: () -> Unit)

/**
 * Touch-adapted corner-anchored spring fan: secondary actions hide physically behind the card's
 * top-right corner and travel out along an offset contour concentric with [cornerRadius].
 *
 * Includes an optional rotating corner handle ([showCornerHandle]) for touchscreen discoverability,
 * 48dp accessible touch targets, and 0 recompositions/frame via `graphicsLayer`.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CornerActionFanCard(
    actions: List<CornerFanAction>,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    dotSize: Dp = 40.dp,
    gap: Dp = 12.dp,
    staggerMs: Long = 45L,
    showCornerHandle: Boolean = true,
    handleContentDescription: String? = null,
    cardContent: @Composable BoxScope.() -> Unit,
) {
    val performHaptic = rememberMedLogHaptics()
    val density = LocalDensity.current
    val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val handleRotation by animateFloatAsState(
        targetValue = if (expanded) 45f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "corner_fan_handle_rotation",
    )
    val springs = remember(actions.size) { List(actions.size) { Animatable(0f) } }

    LaunchedEffect(expanded, actions.size) {
        val count = actions.size
        springs.forEachIndexed { index, anim ->
            val order = if (expanded) index else (count - 1 - index)
            launch {
                if (staggerMs > 0L && order > 0) delay(order * staggerMs)
                anim.animateTo(
                    targetValue = if (expanded) 1f else 0f,
                    animationSpec = spatialSpec,
                )
            }
        }
    }

    val airReserve = gap + dotSize
    val dotRadiusPx = with(density) { (dotSize / 2).toPx() }
    val cornerPx = with(density) { cornerRadius.toPx() }
    val offsetPx = with(density) { (gap + dotSize / 2).toPx() }
    val spacingPx = with(density) { (dotSize + 10.dp).toPx() }

    val spots = remember(actions.size, spacingPx, cornerPx, offsetPx) {
        CornerContourMath.computeFanSpots(
            count = actions.size,
            spacing = spacingPx,
            cornerRadius = cornerPx,
            offset = offsetPx,
        )
    }
    val hidePoint = remember(cornerPx, dotRadiusPx) {
        CornerContourMath.computeHidePoint(cornerRadius = cornerPx, dotRadius = dotRadiusPx)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = airReserve, end = airReserve),
    ) {
        actions.forEachIndexed { index, action ->
            CornerFanActionButton(
                action = action,
                spot = spots[index],
                hidePoint = hidePoint,
                progress = springs[index].value,
                expanded = expanded,
                dotSize = dotSize,
                onSelect = {
                    performHaptic(MedLogHapticEffect.TOGGLE)
                    onExpandedChange(false)
                    action.onClick()
                },
            )
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .zIndex(1f),
            shape = RoundedCornerShape(cornerRadius),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Box {
                cardContent()
                if (showCornerHandle && actions.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            performHaptic(MedLogHapticEffect.TOGGLE)
                            onExpandedChange(!expanded)
                        },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp),
                    ) {
                        MedLogIcon(
                            icon = MedLogIcons.Add,
                            contentDescription = handleContentDescription,
                            modifier = Modifier
                                .size(18.dp)
                                .graphicsLayer { rotationZ = handleRotation },
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.CornerFanActionButton(
    action: CornerFanAction,
    spot: ContourPoint,
    hidePoint: Pair<Float, Float>,
    progress: Float,
    expanded: Boolean,
    dotSize: Dp,
    onSelect: () -> Unit,
) {
    val isVisible = expanded || progress > 0.02f
    Surface(
        onClick = { if (expanded) onSelect() },
        enabled = expanded,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shadowElevation = 2.dp,
        modifier = Modifier
            .align(Alignment.TopEnd)
            .zIndex(if (progress > 0.5f) 2f else 0f)
            .minimumInteractiveComponentSize()
            .size(dotSize)
            .graphicsLayer {
                val u = progress.coerceIn(0f, 1.4f)
                translationX = hidePoint.first + (spot.x - hidePoint.first) * u
                translationY = hidePoint.second + (spot.y - hidePoint.second) * u
                val pop = 0.82f + 0.18f * u.coerceAtMost(1f)
                scaleX = pop
                scaleY = pop
                alpha = if (isVisible) 1f else 0f
            }
            .semantics {
                if (!expanded) {
                    hideFromAccessibility()
                } else {
                    role = Role.Button
                    contentDescription = action.label
                }
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            MedLogIcon(
                icon = action.icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
