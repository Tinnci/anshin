package com.driezy.medlog.ui.components.expressive

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.driezy.medlog.ui.util.MedLogHapticEffect
import com.driezy.medlog.ui.util.rememberMedLogHaptics

/**
 * M3E segmented radio control where a single physical pill thumb slides across slots using
 * `fastSpatialSpec` (deferring reads to `graphicsLayer` for 0 recompositions/frame).
 *
 * When paired with [EqualAreaAspectFrame], the thumb arrives ahead of the frame morph to create
 * clear cause-and-effect motion choreography.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun <T> SlidingThumbSegmentedControl(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 44.dp,
    cornerRadius: Dp = 22.dp,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    thumbColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    selectedContentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    unselectedContentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    itemContent: @Composable BoxScope.(option: T, isSelected: Boolean) -> Unit,
) {
    if (options.isEmpty()) return
    val performHaptic = rememberMedLogHaptics()
    val selectedIndex = options.indexOf(selected).coerceAtLeast(0)
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "sliding_thumb_index",
    )
    val trackPadding = 4.dp
    val thumbCorner = (cornerRadius - trackPadding).coerceAtLeast(4.dp)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(cornerRadius))
            .background(containerColor)
            .padding(trackPadding),
    ) {
        val slotWidth = maxWidth / options.size

        // Single physical thumb sliding across slots (graphicsLayer avoids relayout/recomposition).
        Box(
            modifier = Modifier
                .width(slotWidth)
                .fillMaxHeight()
                .graphicsLayer {
                    translationX = animatedIndex * slotWidth.toPx()
                }
                .clip(RoundedCornerShape(thumbCorner))
                .background(thumbColor),
        )

        Row(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEach { option ->
                val isSelected = option == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(thumbCorner))
                        .semantics {
                            role = Role.RadioButton
                            this.selected = isSelected
                        }
                        .clickable {
                            if (!isSelected) {
                                performHaptic(MedLogHapticEffect.TOGGLE)
                                onSelect(option)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val contentColor = if (isSelected) selectedContentColor else unselectedContentColor
                    CompositionLocalProvider(LocalContentColor provides contentColor) {
                        itemContent(option, isSelected)
                    }
                }
            }
        }
    }
}

/**
 * Equal-area morphing frame inside a fixed bounding stage: animates `width` and `height` (never
 * `scale`, preserving crisp [cornerRadius]) so switching between landscape, square, and portrait
 * reads as reframing rather than resizing and never shifts controls below.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun EqualAreaAspectFrame(
    aspectRatio: Float,
    targetAreaDpSquared: Float,
    stageSize: Dp,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    content: @Composable BoxScope.() -> Unit,
) {
    val target = EqualAreaAspectMath.computeSize(aspectRatio = aspectRatio, targetArea = targetAreaDpSquared)
    val motionSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Dp>()
    val animatedWidth by animateDpAsState(
        targetValue = target.width.dp,
        animationSpec = motionSpec,
        label = "equal_area_width",
    )
    val animatedHeight by animateDpAsState(
        targetValue = target.height.dp,
        animationSpec = motionSpec,
        label = "equal_area_height",
    )

    Box(
        modifier = modifier.size(stageSize),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.size(width = animatedWidth, height = animatedHeight),
            shape = RoundedCornerShape(cornerRadius),
            color = containerColor,
            tonalElevation = 2.dp,
        ) {
            Box(contentAlignment = Alignment.Center, content = content)
        }
    }
}
