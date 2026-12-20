package com.driezy.medlog.capability.ocr

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driezy.medlog.R
import com.driezy.medlog.data.model.Drug
import com.driezy.medlog.ui.components.CameraGuidancePill
import com.driezy.medlog.ui.components.CameraPermissionGate
import com.driezy.medlog.ui.components.CameraReadinessPanel
import com.driezy.medlog.ui.components.ProcessingOverlay
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.theme.MedLogSpacing
import com.driezy.medlog.ui.util.medicationNameLanguage
import com.driezy.medlog.ui.util.performConfirmHapticFeedback
import com.driezy.medlog.ui.util.rememberDrugCategoryLabels

private const val MEDICATION_OCR_FRAME_WIDTH = 0.88f
private const val MEDICATION_OCR_FRAME_ASPECT = 2.8f

/**
 * 通用 OCR 扫描页面：使用 CameraX 拍照 + ML Kit 文字识别。
 *
 * 用户拍照后显示识别到的文本块列表，点击即选中并返回。
 *
 * @param onResult 用户选中某条文字后回调
 * @param onBack   返回按钮回调
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OcrScannerPage(
    onResult: (String) -> Unit,
    onBack: () -> Unit,
    onDrugSelected: ((Drug) -> Unit)? = null,
    viewModel: OcrScannerViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val language = medicationNameLanguage()
    LaunchedEffect(language) { viewModel.onAction(OcrScannerUiAction.LanguageChanged(language)) }
    OcrScannerContent(
        state = state,
        language = language,
        onAction = viewModel::onAction,
        onResult = onResult,
        onDrugSelected = onDrugSelected,
        onBack = onBack,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OcrScannerContent(
    state: OcrScannerUiState,
    language: String,
    onAction: (OcrScannerUiAction) -> Unit,
    onResult: (String) -> Unit,
    onDrugSelected: ((Drug) -> Unit)?,
    onBack: () -> Unit,
) {
    val motionScheme = MaterialTheme.motionScheme
    val view = LocalView.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ocr_scan_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        MedLogIcon(MedLogIcons.ArrowBack, contentDescription = stringResource(R.string.common_back_cd))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            CameraPermissionGate {
                AnimatedContent(
                    targetState = state.showResults,
                    transitionSpec = {
                        (
                            fadeIn(motionScheme.defaultEffectsSpec()) +
                                slideInVertically(motionScheme.defaultSpatialSpec()) { it / 8 }
                            )
                            .togetherWith(
                                fadeOut(motionScheme.fastEffectsSpec()) +
                                    slideOutVertically(motionScheme.fastSpatialSpec()) { -it / 8 },
                            )
                    },
                    label = "ocr_content",
                ) { resultsVisible ->
                    if (!resultsVisible) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            OcrCameraPreview(
                                modifier = Modifier.fillMaxSize(),
                                isProcessing = state.isProcessing,
                                frameWidthFraction = MEDICATION_OCR_FRAME_WIDTH,
                                frameAspectRatio = MEDICATION_OCR_FRAME_ASPECT,
                                onCaptureRequested = { onAction(OcrScannerUiAction.CaptureRequested) },
                                onCapture = { imageProxy, region ->
                                    onAction(OcrScannerUiAction.ImageCaptured(imageProxy, region))
                                },
                            )
                            CameraGuidancePill(
                                text = stringResource(R.string.ocr_scan_hint),
                                icon = MedLogIcons.DocumentScanner,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 16.dp, start = 24.dp, end = 24.dp),
                            )
                            CameraReadinessPanel(
                                fillFrameText = stringResource(R.string.ocr_guidance_fill_frame),
                                holdSteadyText = stringResource(R.string.ocr_guidance_hold_steady),
                                avoidGlareText = stringResource(R.string.ocr_guidance_avoid_glare),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(
                                        start = MedLogSpacing.Large,
                                        end = MedLogSpacing.Large,
                                        bottom = 132.dp,
                                    ),
                            )
                            ProcessingOverlay(
                                visible = state.isProcessing,
                                text = stringResource(R.string.ocr_processing),
                                elevated = false,
                            )
                        }
                    } else {
                        OcrResultList(
                            output = state.recognitionOutput,
                            suggestedDrugs = state.suggestedDrugs,
                            language = language,
                            onSelect = { text ->
                                view.performConfirmHapticFeedback()
                                onResult(text.trim())
                            },
                            onDrugSelected = onDrugSelected?.let { callback ->
                                { drug ->
                                    view.performConfirmHapticFeedback()
                                    callback(drug)
                                }
                            },
                            onRetry = { onAction(OcrScannerUiAction.Retry) },
                        )
                    }
                }
            }
        }
    }
}

// ── 识别结果列表 ─────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OcrResultList(
    output: OcrRecognitionOutput,
    suggestedDrugs: List<Drug>,
    language: String,
    onSelect: (String) -> Unit,
    onDrugSelected: ((Drug) -> Unit)?,
    onRetry: () -> Unit,
) {
    val motionScheme = MaterialTheme.motionScheme
    val categoryLabels = rememberDrugCategoryLabels()
    val texts = output.mergedTexts

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            tonalElevation = 1.dp,
        ) {
            Text(
                text = if (texts.isNotEmpty()) {
                    stringResource(R.string.ocr_result_hint)
                } else {
                    stringResource(R.string.ocr_no_text_found)
                },
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = MedLogSpacing.Large, vertical = MedLogSpacing.Large),
            )
        }

        if (texts.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    MedLogIcon(
                        MedLogIcons.RefreshDisplay48,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.ocr_no_text_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 32.dp),
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = MedLogSpacing.Large, vertical = MedLogSpacing.Medium),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (suggestedDrugs.isNotEmpty() && onDrugSelected != null) {
                    item(key = "matched_drugs_header") {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.ocr_matched_drugs_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = stringResource(R.string.ocr_matched_drugs_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    itemsIndexed(suggestedDrugs, key = { _, drug -> "matched_${drug.name}" }) { _, drug ->
                        OcrMatchedDrugCard(
                            drug = drug,
                            language = language,
                            categoryLabel = categoryLabels.label(drug.category, drug.isTcm),
                            onClick = { onDrugSelected(drug) },
                        )
                    }
                    item(key = "raw_texts_header") {
                        Text(
                            text = stringResource(R.string.ocr_raw_texts_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(top = MedLogSpacing.Small),
                        )
                    }
                }
                output.groups.forEachIndexed { groupIndex, group ->
                    item(key = "source_${group.source}") {
                        OcrSourceHeader(
                            source = group.source,
                            count = group.texts.size,
                            modifier = Modifier.padding(top = if (groupIndex == 0) 0.dp else MedLogSpacing.Small),
                        )
                    }
                    itemsIndexed(group.texts, key = { index, text -> "${group.source}_$index:$text" }) { index, text ->
                        val animationsEnabled = remember { ValueAnimator.areAnimatorsEnabled() }
                        val animatedAlpha = remember { Animatable(0f) }
                        val animatedOffset = remember { Animatable(24f) }
                        LaunchedEffect(animationsEnabled, groupIndex, index) {
                            if (animationsEnabled) {
                                kotlinx.coroutines.delay((groupIndex * 3 + index) * 50L)
                                animatedAlpha.animateTo(
                                    1f,
                                    animationSpec = motionScheme.defaultEffectsSpec(),
                                )
                            } else {
                                animatedAlpha.snapTo(1f)
                            }
                        }
                        LaunchedEffect(animationsEnabled, groupIndex, index) {
                            if (animationsEnabled) {
                                kotlinx.coroutines.delay((groupIndex * 3 + index) * 50L)
                                animatedOffset.animateTo(
                                    0f,
                                    animationSpec = motionScheme.defaultEffectsSpec(),
                                )
                            } else {
                                animatedOffset.snapTo(0f)
                            }
                        }

                        Card(
                            onClick = { onSelect(text) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    alpha = animatedAlpha.value
                                    translationY = animatedOffset.value
                                },
                            shape = MaterialTheme.shapes.medium,
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ),
                        ) {
                            ListItem(
                                content = {
                                    Text(
                                        text = text,
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                },
                                leadingContent = {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = "${index + 1}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        FilledTonalButton(
            onClick = onRetry,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            MedLogIcon(
                MedLogIcons.Refresh,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.ocr_retry))
        }
    }
}

@Composable
private fun OcrMatchedDrugCard(drug: Drug, language: String, categoryLabel: String, onClick: () -> Unit) {
    val tcmSuffix = if (drug.isTcm) stringResource(R.string.add_tcm_suffix) else ""
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        ListItem(
            content = {
                Text(
                    text = drug.localizedName(language),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            },
            supportingContent = {
                Text(
                    text = categoryLabel + tcmSuffix,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                )
            },
            leadingContent = {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        MedLogIcon(
                            icon = if (drug.isTcm) MedLogIcons.LocalFlorist else MedLogIcons.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            },
            trailingContent = {
                MedLogIcon(
                    icon = MedLogIcons.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            },
            colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        )
    }
}

@Composable
private fun OcrSourceHeader(source: OcrResultSource, count: Int, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(source.labelRes()),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = pluralStringResource(R.plurals.ocr_result_source_count, count, count),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun OcrResultSource.labelRes(): Int = when (this) {
    OcrResultSource.ML_KIT_ORIGINAL -> R.string.ocr_source_mlkit_original
    OcrResultSource.PREPROCESSED_VARIANTS -> R.string.ocr_source_preprocessed
    OcrResultSource.SEVEN_SEGMENT_MODEL -> R.string.ocr_source_seven_segment
    OcrResultSource.LCD_CROP_MODEL -> R.string.ocr_source_lcd_crop
}
