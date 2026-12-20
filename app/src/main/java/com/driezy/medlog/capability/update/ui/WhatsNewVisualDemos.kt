package com.driezy.medlog.capability.update.ui

import android.animation.ValueAnimator
import android.graphics.drawable.Animatable
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.driezy.medlog.R
import com.driezy.medlog.capability.update.application.DecodedVisualMedia
import com.driezy.medlog.capability.update.application.isMeteredOrPowerSave
import com.driezy.medlog.capability.update.model.DEMO_KEY_BP_WAVEFORM
import com.driezy.medlog.capability.update.model.DEMO_KEY_INTERACTION_RADAR
import com.driezy.medlog.capability.update.model.DEMO_KEY_MIRROR_RACING
import com.driezy.medlog.capability.update.model.DEMO_KEY_PALETTE_MOTION
import com.driezy.medlog.capability.update.model.DEMO_KEY_SECURITY_VERIFY
import com.driezy.medlog.capability.update.model.DEMO_KEY_SMART_SCAN
import com.driezy.medlog.capability.update.model.DEMO_KEY_STREAK_CELEBRATION
import com.driezy.medlog.capability.update.model.DEMO_KEY_SWIPE_GESTURE
import com.driezy.medlog.capability.update.model.DEMO_KEY_TRAVEL_TIMEZONE
import com.driezy.medlog.capability.update.model.DEMO_KEY_UPDATER_SPEED
import com.driezy.medlog.capability.update.model.DEMO_KEY_VOICE_WAVE
import com.driezy.medlog.capability.update.model.DEMO_KEY_WHATS_NEW_CAROUSEL
import com.driezy.medlog.capability.update.model.UpdateNoteCategory
import com.driezy.medlog.capability.update.model.UpdateVisualDto
import com.driezy.medlog.capability.update.model.inferDefaultDemoKey
import com.driezy.medlog.ui.components.expressive.BpWaveformDemo
import com.driezy.medlog.ui.components.expressive.InteractionRadarDemo
import com.driezy.medlog.ui.components.expressive.SmartScanDemo
import com.driezy.medlog.ui.components.expressive.StreakCelebrationDemo
import com.driezy.medlog.ui.components.expressive.SwipeGestureDemo
import com.driezy.medlog.ui.components.expressive.TravelTimezoneDemo
import com.driezy.medlog.ui.components.expressive.VoiceWaveDemo
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.theme.MedLogSpacing
import kotlinx.coroutines.launch

typealias VisualMediaLoader = suspend (
    url: String,
    expectedSha256: String?,
    maxBytes: Long,
    allowNetwork: Boolean,
    allowAnimation: Boolean,
) -> DecodedVisualMedia?

/**
 * Renders the visual header slot for a carousel card using a strict, non-blocking fallback chain:
 * animated WebP (API 28+ `ImageDecoder`, only plays on the active page) -> static image
 * (with dark-mode scrim & metered guard) -> native Compose micro-demo -> category illustration.
 */
@Composable
internal fun WhatsNewVisualSlot(
    category: UpdateNoteCategory,
    visual: UpdateVisualDto?,
    isCurrentPage: Boolean,
    isNearCurrentPage: Boolean,
    height: Dp,
    @DrawableRes fallbackIcon: Int,
    containerColor: Color,
    contentColor: Color,
    loadMedia: VisualMediaLoader?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()
    val languageTag = LocalConfiguration.current.locales.get(0)?.toLanguageTag().orEmpty()
    val imageUrl = visual?.resolveImageUrl(isDark)
    val altText = visual?.localizedAlt(languageTag)
    val demoKey = visual?.demoKey?.takeIf { it.isNotBlank() } ?: inferDefaultDemoKey(category)
    val restrictAutoFetch = remember(context) { isMeteredOrPowerSave(context) }
    val animationsEnabled = remember { ValueAnimator.areAnimatorsEnabled() }
    val allowAnimation = animationsEnabled && !restrictAutoFetch

    var loadedMedia by remember(imageUrl) { mutableStateOf<DecodedVisualMedia?>(null) }
    var fetchAttempted by remember(imageUrl) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(imageUrl, isNearCurrentPage, loadMedia, allowAnimation) {
        val readyToLoad = imageUrl != null && isNearCurrentPage && loadMedia != null
        if (readyToLoad && loadedMedia == null) {
            val allowNetwork = !restrictAutoFetch
            loadedMedia = loadMedia(imageUrl, visual.sha256, visual.safeMaxBytes(), allowNetwork, allowAnimation)
            if (allowNetwork) fetchAttempted = true
        }
    }

    val shape = RoundedCornerShape(18.dp)
    val needsDarkBorder = isDark && loadedMedia != null && visual?.hasDedicatedDarkAsset(true) == false
    val border = if (needsDarkBorder) {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    } else {
        null
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .then(visualSemanticsModifier(altText)),
        shape = shape,
        color = containerColor.copy(alpha = 0.55f),
        border = border,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            VisualSlotContent(
                media = loadedMedia,
                isCurrentPage = isCurrentPage,
                allowAnimation = allowAnimation,
                altText = altText,
                applyDarkScrim = needsDarkBorder,
                demoKey = demoKey,
                fallbackIcon = fallbackIcon,
                containerColor = containerColor,
                contentColor = contentColor,
            )

            if (canShowLoadPreviewChip(imageUrl, loadedMedia, loadMedia, restrictAutoFetch, fetchAttempted)) {
                LoadPreviewChip(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(MedLogSpacing.Small),
                    onClick = {
                        fetchAttempted = true
                        scope.launch {
                            val targetUrl = imageUrl ?: return@launch
                            loadedMedia = loadMedia?.invoke(
                                targetUrl,
                                visual.sha256,
                                visual.safeMaxBytes(),
                                true,
                                allowAnimation,
                            )
                        }
                    },
                )
            }
        }
    }
}

private fun visualSemanticsModifier(altText: String?): Modifier = if (!altText.isNullOrBlank()) {
    Modifier.clearAndSetSemantics { contentDescription = altText }
} else {
    Modifier.clearAndSetSemantics {}
}

private fun canShowLoadPreviewChip(
    imageUrl: String?,
    loadedMedia: DecodedVisualMedia?,
    loadMedia: VisualMediaLoader?,
    restrictAutoFetch: Boolean,
    fetchAttempted: Boolean,
): Boolean = imageUrl != null && loadedMedia == null && loadMedia != null && restrictAutoFetch && !fetchAttempted

@Composable
private fun VisualSlotContent(
    media: DecodedVisualMedia?,
    isCurrentPage: Boolean,
    allowAnimation: Boolean,
    altText: String?,
    applyDarkScrim: Boolean,
    demoKey: String?,
    @DrawableRes fallbackIcon: Int,
    containerColor: Color,
    contentColor: Color,
) {
    Crossfade(targetState = media, label = "whats_new_visual") { current ->
        when (current) {
            is DecodedVisualMedia.StaticBitmap -> {
                Box(modifier = Modifier.fillMaxSize()) {
                    Image(
                        bitmap = current.bitmap.asImageBitmap(),
                        contentDescription = altText,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (applyDarkScrim) {
                        Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.16f)))
                    }
                }
            }
            is DecodedVisualMedia.Animated -> {
                Box(modifier = Modifier.fillMaxSize()) {
                    AnimatedDrawableView(
                        drawable = current.drawable,
                        isPlaying = isCurrentPage && allowAnimation,
                        contentDescription = altText,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (applyDarkScrim) {
                        Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.16f)))
                    }
                }
            }
            null -> ComposeDemoOrPlaceholder(
                demoKey = demoKey,
                isPlaying = isCurrentPage && allowAnimation,
                fallbackIcon = fallbackIcon,
                containerColor = containerColor,
                contentColor = contentColor,
            )
        }
    }
}

@Composable
private fun AnimatedDrawableView(
    drawable: android.graphics.drawable.Drawable,
    isPlaying: Boolean,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    DisposableEffect(drawable, isPlaying) {
        if (drawable is Animatable) {
            if (isPlaying) drawable.start() else drawable.stop()
        }
        onDispose {
            if (drawable is Animatable) {
                drawable.stop()
            }
        }
    }
    AndroidView(
        factory = { ctx ->
            ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                this.contentDescription = contentDescription
                setImageDrawable(drawable)
            }
        },
        update = { imageView ->
            imageView.contentDescription = contentDescription
            if (imageView.drawable !== drawable) {
                imageView.setImageDrawable(drawable)
            }
        },
        modifier = modifier,
    )
}

@Composable
private fun LoadPreviewChip(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = stringResource(R.string.whats_new_load_preview),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

private val UPDATE_DEMO_KEYS = setOf(
    DEMO_KEY_MIRROR_RACING,
    DEMO_KEY_UPDATER_SPEED,
    DEMO_KEY_SECURITY_VERIFY,
    DEMO_KEY_WHATS_NEW_CAROUSEL,
    DEMO_KEY_PALETTE_MOTION,
)

private val FEATURE_DEMO_KEYS = setOf(
    DEMO_KEY_BP_WAVEFORM,
    DEMO_KEY_INTERACTION_RADAR,
    DEMO_KEY_SMART_SCAN,
    DEMO_KEY_TRAVEL_TIMEZONE,
    DEMO_KEY_STREAK_CELEBRATION,
    DEMO_KEY_VOICE_WAVE,
    DEMO_KEY_SWIPE_GESTURE,
)

@Composable
private fun ComposeDemoOrPlaceholder(
    demoKey: String?,
    isPlaying: Boolean,
    @DrawableRes fallbackIcon: Int,
    containerColor: Color,
    contentColor: Color,
) {
    val animationsEnabled = remember { ValueAnimator.areAnimatorsEnabled() }
    val key = demoKey?.trim()?.lowercase()
    when {
        key in UPDATE_DEMO_KEYS -> UpdateMicroDemo(
            key = key,
            active = isPlaying && animationsEnabled,
            contentColor = contentColor,
        )
        key in FEATURE_DEMO_KEYS -> FeatureMicroDemo(
            key = key,
            isPlaying = isPlaying,
            animationsEnabled = animationsEnabled,
            contentColor = contentColor,
        )
        else -> CategoryIllustrationPlaceholder(fallbackIcon, containerColor, contentColor)
    }
}

@Composable
private fun UpdateMicroDemo(key: String?, active: Boolean, contentColor: Color) {
    when (key) {
        DEMO_KEY_MIRROR_RACING -> MirrorRacingDemo(active)
        DEMO_KEY_UPDATER_SPEED -> UpdaterSpeedDemo(active)
        DEMO_KEY_SECURITY_VERIFY -> SecurityVerifyDemo(active, contentColor)
        DEMO_KEY_WHATS_NEW_CAROUSEL -> MiniCarouselDemo(active, contentColor)
        DEMO_KEY_PALETTE_MOTION -> PaletteMotionDemo(active)
    }
}

@Composable
private fun FeatureMicroDemo(key: String?, isPlaying: Boolean, animationsEnabled: Boolean, contentColor: Color) {
    when (key) {
        DEMO_KEY_BP_WAVEFORM -> BpWaveformDemo(
            isPlaying = isPlaying,
            animationsEnabled = animationsEnabled,
            accentColor = contentColor,
        )
        DEMO_KEY_INTERACTION_RADAR -> InteractionRadarDemo(
            isPlaying = isPlaying,
            animationsEnabled = animationsEnabled,
        )
        DEMO_KEY_SMART_SCAN -> SmartScanDemo(
            isPlaying = isPlaying,
            animationsEnabled = animationsEnabled,
            accentColor = contentColor,
        )
        DEMO_KEY_TRAVEL_TIMEZONE -> TravelTimezoneDemo(
            isPlaying = isPlaying,
            animationsEnabled = animationsEnabled,
            accentColor = contentColor,
        )
        DEMO_KEY_STREAK_CELEBRATION -> StreakCelebrationDemo(
            isPlaying = isPlaying,
            animationsEnabled = animationsEnabled,
            accentColor = contentColor,
        )
        DEMO_KEY_VOICE_WAVE -> VoiceWaveDemo(
            isPlaying = isPlaying,
            animationsEnabled = animationsEnabled,
            accentColor = contentColor,
        )
        DEMO_KEY_SWIPE_GESTURE -> SwipeGestureDemo(
            isPlaying = isPlaying,
            animationsEnabled = animationsEnabled,
            accentColor = contentColor,
        )
    }
}

@Composable
private fun MirrorRacingDemo(animationsEnabled: Boolean) {
    val phase = if (animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "mirror_race")
        val value by transition.animateFloat(
            initialValue = 0.25f,
            targetValue = 0.95f,
            animationSpec = infiniteRepeatable(tween(1800), RepeatMode.Reverse),
            label = "race_phase",
        )
        value
    } else {
        0.78f
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = MedLogSpacing.Medium, vertical = MedLogSpacing.Small),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        listOf(1.0f, 0.72f, 0.48f).forEachIndexed { idx, factor ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            if (idx == 0) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                        ),
                )
                LinearProgressIndicator(
                    progress = { (phase * factor).coerceIn(0.1f, 1f) },
                    modifier = Modifier.weight(1f).height(6.dp),
                    strokeCap = StrokeCap.Round,
                    color = if (idx == 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
                    },
                )
            }
        }
    }
}

@Composable
private fun UpdaterSpeedDemo(animationsEnabled: Boolean) {
    val progress = if (animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "updater_speed")
        val value by transition.animateFloat(
            initialValue = 0.15f,
            targetValue = 0.92f,
            animationSpec = infiniteRepeatable(tween(2200), RepeatMode.Restart),
            label = "speed_progress",
        )
        value
    } else {
        0.64f
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = MedLogSpacing.Medium),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MedLogIcon(
                MedLogIcons.Speed,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)) {
                Text(
                    text = "${(progress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(8.dp),
            strokeCap = StrokeCap.Round,
        )
    }
}

@Composable
private fun SecurityVerifyDemo(animationsEnabled: Boolean, accentColor: Color) {
    val pulse = if (animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "security_pulse")
        val value by transition.animateFloat(
            initialValue = 0.9f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(tween(1200), RepeatMode.Reverse),
            label = "shield_scale",
        )
        value
    } else {
        1f
    }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .graphicsLayer {
                    scaleX = pulse
                    scaleY = pulse
                }
                .clip(CircleShape)
                .background(accentColor.copy(alpha = 0.16f)),
        )
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
            modifier = Modifier.size(44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                MedLogIcon(
                    MedLogIcons.VerifiedUser,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

@Composable
private fun MiniCarouselDemo(animationsEnabled: Boolean, accentColor: Color) {
    val shift = if (animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "mini_carousel")
        val value by transition.animateFloat(
            initialValue = -6f,
            targetValue = 6f,
            animationSpec = infiniteRepeatable(tween(1600), RepeatMode.Reverse),
            label = "card_shift",
        )
        value
    } else {
        0f
    }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.offset(x = shift.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                modifier = Modifier.size(width = 48.dp, height = 52.dp),
            ) {}
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = accentColor.copy(alpha = 0.22f),
                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.5f)),
                modifier = Modifier.size(width = 76.dp, height = 64.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    MedLogIcon(
                        MedLogIcons.AutoAwesome,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                modifier = Modifier.size(width = 48.dp, height = 52.dp),
            ) {}
        }
    }
}

@Composable
private fun PaletteMotionDemo(animationsEnabled: Boolean) {
    val pulse = if (animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "palette_motion")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1800), RepeatMode.Reverse),
            label = "dot_wave",
        )
        value
    } else {
        0.5f
    }
    val colors = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.secondary,
        MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.primaryContainer,
    )
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            colors.forEachIndexed { idx, color ->
                val wave = ((pulse + idx * 0.2f) % 1f)
                val size = 24.dp + (10.dp * wave)
                Box(
                    modifier = Modifier
                        .size(size)
                        .clip(CircleShape)
                        .background(color),
                )
            }
        }
    }
}

@Composable
private fun CategoryIllustrationPlaceholder(@DrawableRes icon: Int, containerColor: Color, contentColor: Color) {
    val gradient = Brush.linearGradient(
        colors = listOf(
            containerColor.copy(alpha = 0.85f),
            containerColor.copy(alpha = 0.35f),
        ),
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(gradient),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
            modifier = Modifier.width(48.dp).height(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                MedLogIcon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(24.dp))
            }
        }
    }
}
