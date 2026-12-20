package com.driezy.medlog.capability.update.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.driezy.medlog.R
import com.driezy.medlog.capability.update.model.UpdateNoteCard
import com.driezy.medlog.capability.update.model.UpdateNoteCategory
import com.driezy.medlog.capability.update.model.WhatsNewState
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.theme.MedLogMotion
import com.driezy.medlog.ui.theme.MedLogSpacing
import com.driezy.medlog.ui.util.MedLogHapticEffect
import com.driezy.medlog.ui.util.rememberMedLogHaptics
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

private val CAROUSEL_CARD_HEIGHT = 288.dp
private val CAROUSEL_CARD_HEIGHT_COMPACT = 228.dp
private val VISUAL_HEIGHT_DEFAULT = 96.dp
private val VISUAL_HEIGHT_LARGE_FONT = 56.dp

/**
 * Post-update Material 3 Expressive carousel sheet displaying what changed after an app upgrade.
 *
 * Page 0 is a hero summary card for the newly installed version, followed by swipeable note cards
 * parsed from the release changelog (or a concise fallback card when notes are unavailable).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsNewCarouselSheet(
    state: WhatsNewState,
    onDismiss: () -> Unit,
    onViewFullNotes: (() -> Unit)? = null,
    loadVisualMedia: VisualMediaLoader? = null,
) {
    val performHaptic = rememberMedLogHaptics()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val cards = state.cards.ifEmpty {
        listOf(
            UpdateNoteCard(
                category = UpdateNoteCategory.FEATURE,
                title = null,
                items = listOf(stringResource(R.string.whats_new_fallback_body)),
            ),
        )
    }
    val totalPages = 1 + cards.size
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { totalPages })

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val isShortViewport = maxHeight < 520.dp
            val isLargeFont = density.fontScale >= 1.3f
            val cardHeight = if (isShortViewport) CAROUSEL_CARD_HEIGHT_COMPACT else CAROUSEL_CARD_HEIGHT
            val visualHeight = when {
                isShortViewport -> 0.dp
                isLargeFont -> VISUAL_HEIGHT_LARGE_FONT
                else -> VISUAL_HEIGHT_DEFAULT
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = MedLogSpacing.Large),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                WhatsNewHeader(
                    version = state.version,
                    fromVersion = state.fromVersion,
                    releaseCount = state.releaseCount,
                )
                Spacer(modifier = Modifier.height(MedLogSpacing.Medium))

                HorizontalPager(
                    state = pagerState,
                    contentPadding = PaddingValues(horizontal = 24.dp),
                    pageSpacing = 12.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) { page ->
                    val offset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                        .absoluteValue
                        .coerceIn(0f, 1f)
                    val isNearCurrent = (page - pagerState.currentPage).absoluteValue <= 1
                    val cardModifier = Modifier
                        .fillMaxWidth()
                        .height(cardHeight)
                        .graphicsLayer {
                            val scale = lerp(1f, 0.94f, offset)
                            scaleX = scale
                            scaleY = scale
                            alpha = lerp(1f, 0.68f, offset)
                        }
                    if (page == 0) {
                        WhatsNewHeroCard(
                            version = state.version,
                            fromVersion = state.fromVersion,
                            releaseCount = state.releaseCount,
                            cardCount = cards.size,
                            isTruncated = state.isTruncated,
                            modifier = cardModifier,
                        )
                    } else {
                        WhatsNewDetailCard(
                            card = cards[page - 1],
                            visualHeight = visualHeight,
                            isCurrentPage = page == pagerState.currentPage,
                            isNearCurrentPage = isNearCurrent,
                            loadMedia = loadVisualMedia,
                            modifier = cardModifier,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(MedLogSpacing.Medium))
                CarouselDots(
                    currentPage = pagerState.currentPage,
                    pageCount = totalPages,
                    onSelectPage = { target ->
                        performHaptic(MedLogHapticEffect.TOGGLE)
                        scope.launch { pagerState.animateScrollToPage(target) }
                    },
                )

                Spacer(modifier = Modifier.height(MedLogSpacing.Medium))
                WhatsNewFooter(
                    currentPage = pagerState.currentPage,
                    totalPages = totalPages,
                    isCrossVersion = state.releaseCount > 1 && !state.compareUrl.isNullOrBlank(),
                    onSkip = {
                        performHaptic(MedLogHapticEffect.TOGGLE)
                        onDismiss()
                    },
                    onFullNotes = onViewFullNotes,
                    onBack = {
                        performHaptic(MedLogHapticEffect.TOGGLE)
                        scope.launch {
                            pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
                        }
                    },
                    onNextOrDone = {
                        if (pagerState.currentPage < totalPages - 1) {
                            performHaptic(MedLogHapticEffect.TOGGLE)
                            scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                        } else {
                            performHaptic(MedLogHapticEffect.CONFIRM)
                            onDismiss()
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun WhatsNewHeader(version: String, fromVersion: String?, releaseCount: Int) {
    val badgeLabel = if (releaseCount > 1 && !fromVersion.isNullOrBlank() && fromVersion != version) {
        "v$fromVersion → v$version"
    } else {
        "${stringResource(R.string.whats_new_badge)} · v$version"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MedLogSpacing.Large),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Tiny),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MedLogIcon(
                    MedLogIcons.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = badgeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        Text(
            text = stringResource(R.string.whats_new_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun WhatsNewHeroCard(
    version: String,
    fromVersion: String?,
    releaseCount: Int,
    cardCount: Int,
    isTruncated: Boolean,
    modifier: Modifier = Modifier,
) {
    val isCrossVersion = releaseCount > 1 && !fromVersion.isNullOrBlank() && fromVersion != version
    val gradient = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.secondaryContainer,
        ),
    )
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = Color.Transparent,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(gradient)
                .padding(MedLogSpacing.Large),
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(modifier = Modifier.height(MedLogSpacing.Hairline))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    modifier = Modifier.size(64.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        MedLogIcon(
                            MedLogIcons.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
                ) {
                    Text(
                        text = stringResource(R.string.whats_new_hero_title, version),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = if (isCrossVersion) {
                            pluralStringResource(R.plurals.whats_new_span_summary, releaseCount, releaseCount)
                        } else {
                            stringResource(R.string.whats_new_hero_subtitle)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f),
                        textAlign = TextAlign.Center,
                    )
                    if (isTruncated) {
                        Text(
                            text = stringResource(R.string.whats_new_truncated_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                ) {
                    Text(
                        text = pluralStringResource(R.plurals.whats_new_highlight_count, cardCount, cardCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun WhatsNewDetailCard(
    card: UpdateNoteCard,
    visualHeight: androidx.compose.ui.unit.Dp,
    isCurrentPage: Boolean,
    isNearCurrentPage: Boolean,
    loadMedia: VisualMediaLoader?,
    modifier: Modifier = Modifier,
) {
    val visual = categoryVisual(card.category)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(MedLogSpacing.Medium),
            verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
        ) {
            if (visualHeight > 0.dp) {
                WhatsNewVisualSlot(
                    category = card.category,
                    visual = card.visual,
                    isCurrentPage = isCurrentPage,
                    isNearCurrentPage = isNearCurrentPage,
                    height = visualHeight,
                    fallbackIcon = visual.icon,
                    containerColor = visual.containerColor,
                    contentColor = visual.contentColor,
                    loadMedia = loadMedia,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
            ) {
                Surface(
                    shape = CircleShape,
                    color = visual.containerColor,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        MedLogIcon(
                            visual.icon,
                            contentDescription = null,
                            tint = visual.contentColor,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(visual.labelRes),
                        style = MaterialTheme.typography.labelMedium,
                        color = visual.contentColor,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!card.title.isNullOrBlank()) {
                        Text(
                            text = card.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!card.versionBadge.isNullOrBlank()) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Text(
                            text = card.versionBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
            ) {
                card.items.forEachIndexed { index, item ->
                    val itemVersion = card.itemVersions.getOrNull(index)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(MedLogSpacing.Small),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 7.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(visual.contentColor),
                        )
                        Text(
                            text = item,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        if (!itemVersion.isNullOrBlank()) {
                            Text(
                                text = itemVersion,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (card.collapsedFixCount > 0) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.whats_new_more_fixes,
                            card.collapsedFixCount,
                            card.collapsedFixCount,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = visual.contentColor,
                        modifier = Modifier.padding(start = 14.dp, top = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CarouselDots(currentPage: Int, pageCount: Int, onSelectPage: (Int) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(pageCount) { index ->
            val active = index == currentPage
            val width by animateFloatAsState(
                targetValue = if (active) 24f else 8f,
                animationSpec = MedLogMotion.leadSpatial(),
                label = "whats_new_dot_width",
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
                    )
                    .clickable { onSelectPage(index) },
            )
        }
    }
}

@Composable
private fun WhatsNewFooter(
    currentPage: Int,
    totalPages: Int,
    isCrossVersion: Boolean,
    onSkip: () -> Unit,
    onFullNotes: (() -> Unit)?,
    onBack: () -> Unit,
    onNextOrDone: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MedLogSpacing.Large),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onFullNotes != null && currentPage == totalPages - 1) {
            TextButton(onClick = onFullNotes) {
                Text(
                    stringResource(
                        if (isCrossVersion) {
                            R.string.whats_new_action_compare
                        } else {
                            R.string.whats_new_action_full_notes
                        },
                    ),
                )
            }
        } else {
            TextButton(onClick = onSkip) {
                Text(stringResource(R.string.whats_new_action_skip))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(MedLogSpacing.Small)) {
            if (currentPage > 0) {
                TextButton(onClick = onBack) {
                    Text(stringResource(R.string.whats_new_action_back))
                }
            }
            Button(
                onClick = onNextOrDone,
                shape = MaterialTheme.shapes.medium,
            ) {
                Text(
                    stringResource(
                        if (currentPage < totalPages - 1) {
                            R.string.whats_new_action_next
                        } else {
                            R.string.whats_new_action_done
                        },
                    ),
                )
            }
        }
    }
}

private data class CategoryVisual(
    @DrawableRes val icon: Int,
    @StringRes val labelRes: Int,
    val containerColor: Color,
    val contentColor: Color,
)

@Composable
private fun categoryVisual(category: UpdateNoteCategory): CategoryVisual = when (category) {
    UpdateNoteCategory.FEATURE -> CategoryVisual(
        icon = MedLogIcons.AutoAwesome,
        labelRes = R.string.whats_new_category_feature,
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.primary,
    )
    UpdateNoteCategory.PERFORMANCE -> CategoryVisual(
        icon = MedLogIcons.Speed,
        labelRes = R.string.whats_new_category_performance,
        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.tertiary,
    )
    UpdateNoteCategory.SECURITY -> CategoryVisual(
        icon = MedLogIcons.VerifiedUser,
        labelRes = R.string.whats_new_category_security,
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.secondary,
    )
    UpdateNoteCategory.UI -> CategoryVisual(
        icon = MedLogIcons.Palette,
        labelRes = R.string.whats_new_category_ui,
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    )
    UpdateNoteCategory.FIX -> CategoryVisual(
        icon = MedLogIcons.Healing,
        labelRes = R.string.whats_new_category_fix,
        containerColor = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    )
    UpdateNoteCategory.OTHER -> CategoryVisual(
        icon = MedLogIcons.Notes,
        labelRes = R.string.whats_new_category_other,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
