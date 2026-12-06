package com.driezy.medlog.capability.widgets

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driezy.medlog.R
import com.driezy.medlog.data.repository.ThemeMode
import com.driezy.medlog.data.repository.WidgetColorSource
import com.driezy.medlog.data.repository.WidgetDensityScale
import com.driezy.medlog.data.repository.WidgetTextScale
import com.driezy.medlog.data.repository.WidgetThemeMode
import com.driezy.medlog.di.ApplicationScope
import com.driezy.medlog.feature.settings.SettingsUiAction
import com.driezy.medlog.feature.settings.SettingsWidgetViewModel
import com.driezy.medlog.ui.components.expressive.EqualAreaAspectFrame
import com.driezy.medlog.ui.components.expressive.SlidingThumbSegmentedControl
import com.driezy.medlog.ui.icons.MedLogIcon
import com.driezy.medlog.ui.icons.MedLogIcons
import com.driezy.medlog.ui.theme.MedLogTheme
import com.driezy.medlog.ui.theme.ThemePalette
import com.driezy.medlog.ui.theme.applyMedLogSystemBars
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 小组件设置 Activity—支持两种入口：
 * 1. 桌面长按小组件 → 「小组件设置」（Android 12+ reconfigurable）
 * 2. 主应用「设置」页面 → 「小组件设置」按钮（context.startActivity）
 *
 * SSOT：所有设置均通过 [SettingsWidgetViewModel] 写入同一 DataStore。
 */
@AndroidEntryPoint
class WidgetSettingsActivity : ComponentActivity() {

    @Inject lateinit var widgetRefresher: WidgetRefresher

    @Inject
    @ApplicationScope
    lateinit var applicationScope: CoroutineScope

    override fun onStop() {
        super.onStop()
        applicationScope.launch { widgetRefresher.refreshAll() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // 若从 appwidget configure 流程启动，需返回 RESULT_OK + appWidgetId
        val appWidgetId = intent
            ?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID

        // 默认设置为 RESULT_CANCELED，若用户直接退出或通过手势返回，则代表取消创建小组件
        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            val resultIntent = Intent().apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            setResult(Activity.RESULT_CANCELED, resultIntent)
        }

        setContent {
            val viewModel: SettingsWidgetViewModel = hiltViewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()

            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (uiState.themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> systemDark
            }

            SideEffect {
                applyMedLogSystemBars(darkTheme)
            }

            val isConfigureMode = appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID

            // ── 配置模式下，若触发系统物理返回键或返回手势，需携带 appWidgetId 明确取消并退出 ────────────────────
            if (isConfigureMode) {
                androidx.activity.compose.BackHandler {
                    val resultIntent = Intent().apply {
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    }
                    setResult(Activity.RESULT_CANCELED, resultIntent)
                    finish()
                }
            }

            MedLogTheme(
                darkTheme = darkTheme,
                dynamicColor = uiState.useDynamicColor,
                palette = uiState.themePalette,
            ) {
                WidgetSettingsScreen(
                    isConfigureMode = isConfigureMode,
                    widgetShowActions = uiState.widgetShowActions,
                    widgetThemeMode = uiState.widgetThemeMode,
                    widgetColorSource = uiState.widgetColorSource,
                    widgetPalette = uiState.widgetPalette,
                    widgetDensityScale = uiState.widgetDensityScale,
                    widgetTextScale = uiState.widgetTextScale,
                    onShowActionsChange = {
                        viewModel.onAction(SettingsUiAction.SetWidgetShowActions(it))
                    },
                    onWidgetThemeModeChange = {
                        viewModel.onAction(SettingsUiAction.SetWidgetAppearance(themeMode = it))
                    },
                    onWidgetColorSourceChange = {
                        viewModel.onAction(SettingsUiAction.SetWidgetAppearance(colorSource = it))
                    },
                    onWidgetPaletteChange = {
                        viewModel.onAction(SettingsUiAction.SetWidgetAppearance(palette = it))
                    },
                    onWidgetDensityScaleChange = {
                        viewModel.onAction(SettingsUiAction.SetWidgetAppearance(densityScale = it))
                    },
                    onWidgetTextScaleChange = {
                        viewModel.onAction(SettingsUiAction.SetWidgetAppearance(textScale = it))
                    },
                    onCancel = {
                        val resultIntent = Intent().apply {
                            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                        }
                        setResult(Activity.RESULT_CANCELED, resultIntent)
                        finish()
                    },
                    onConfirm = {
                        val resultIntent = Intent().apply {
                            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                        }
                        setResult(Activity.RESULT_OK, resultIntent)
                        finish()
                    },
                    onClose = {
                        finish()
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun WidgetSettingsScreen(
    isConfigureMode: Boolean,
    widgetShowActions: Boolean,
    widgetThemeMode: WidgetThemeMode,
    widgetColorSource: WidgetColorSource,
    widgetPalette: ThemePalette,
    widgetDensityScale: WidgetDensityScale,
    widgetTextScale: WidgetTextScale,
    onShowActionsChange: (Boolean) -> Unit,
    onWidgetThemeModeChange: (WidgetThemeMode) -> Unit,
    onWidgetColorSourceChange: (WidgetColorSource) -> Unit,
    onWidgetPaletteChange: (ThemePalette) -> Unit,
    onWidgetDensityScaleChange: (WidgetDensityScale) -> Unit,
    onWidgetTextScaleChange: (WidgetTextScale) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (isConfigureMode) {
                            stringResource(R.string.widget_settings_configure_title)
                        } else {
                            stringResource(R.string.widget_settings_title)
                        },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = if (isConfigureMode) onCancel else onClose) {
                        MedLogIcon(
                            if (isConfigureMode) MedLogIcons.Close else MedLogIcons.ArrowBack,
                            contentDescription = stringResource(
                                if (isConfigureMode) R.string.common_action_cancel else R.string.detail_back,
                            ),
                        )
                    }
                },
                actions = {
                    if (isConfigureMode) {
                        TextButton(onClick = onConfirm) {
                            Text(
                                text = stringResource(R.string.common_action_add),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(top = 8.dp),
        ) {
            WidgetEqualAreaPreviewSection(
                widgetThemeMode = widgetThemeMode,
                widgetColorSource = widgetColorSource,
                widgetPalette = widgetPalette,
                widgetDensityScale = widgetDensityScale,
                widgetTextScale = widgetTextScale,
                widgetShowActions = widgetShowActions,
            )
            WidgetChoiceSection(
                title = stringResource(R.string.widget_settings_theme_mode),
                options = listOf(
                    WidgetThemeMode.SYSTEM to stringResource(R.string.widget_settings_theme_system),
                    WidgetThemeMode.APP to stringResource(R.string.widget_settings_theme_app),
                    WidgetThemeMode.LIGHT to stringResource(R.string.settings_theme_light),
                    WidgetThemeMode.DARK to stringResource(R.string.settings_theme_dark),
                ),
                selected = widgetThemeMode,
                onSelected = onWidgetThemeModeChange,
            )
            WidgetChoiceSection(
                title = stringResource(R.string.widget_settings_color_source),
                options = listOf(
                    WidgetColorSource.SYSTEM_DYNAMIC to stringResource(R.string.widget_settings_color_dynamic),
                    WidgetColorSource.APP_THEME to stringResource(R.string.widget_settings_color_app),
                    WidgetColorSource.CUSTOM_PALETTE to stringResource(R.string.widget_settings_color_custom),
                ),
                selected = widgetColorSource,
                onSelected = onWidgetColorSourceChange,
            )
            if (widgetColorSource == WidgetColorSource.CUSTOM_PALETTE) {
                WidgetChoiceSection(
                    title = stringResource(R.string.widget_settings_palette),
                    options = ThemePalette.entries.map { it to it.displayName },
                    selected = widgetPalette,
                    onSelected = onWidgetPaletteChange,
                )
            }
            WidgetChoiceSection(
                title = stringResource(R.string.widget_settings_density),
                options = listOf(
                    WidgetDensityScale.COMPACT to stringResource(R.string.settings_ui_density_compact),
                    WidgetDensityScale.STANDARD to stringResource(R.string.settings_ui_density_standard),
                    WidgetDensityScale.COMFORTABLE to stringResource(R.string.settings_ui_density_comfortable),
                ),
                selected = widgetDensityScale,
                onSelected = onWidgetDensityScaleChange,
            )
            WidgetChoiceSection(
                title = stringResource(R.string.widget_settings_text_size),
                options = listOf(
                    WidgetTextScale.STANDARD to stringResource(R.string.settings_text_size_standard),
                    WidgetTextScale.LARGE to stringResource(R.string.settings_text_size_large),
                ),
                selected = widgetTextScale,
                onSelected = onWidgetTextScaleChange,
            )
            ListItem(
                content = { Text(stringResource(R.string.widget_settings_show_actions)) },
                supportingContent = {
                    Text(
                        if (widgetShowActions) {
                            stringResource(R.string.widget_settings_show_actions_body)
                        } else {
                            stringResource(R.string.widget_settings_status_body)
                        },
                    )
                },
                leadingContent = {
                    MedLogIcon(
                        MedLogIcons.TouchApp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                trailingContent = {
                    Switch(
                        checked = widgetShowActions,
                        onCheckedChange = onShowActionsChange,
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
    }
}

@Composable
private fun WidgetEqualAreaPreviewSection(
    widgetThemeMode: WidgetThemeMode,
    widgetColorSource: WidgetColorSource,
    widgetPalette: ThemePalette,
    widgetDensityScale: WidgetDensityScale,
    widgetTextScale: WidgetTextScale,
    widgetShowActions: Boolean,
) {
    val systemDark = isSystemInDarkTheme()
    val previewDark = when (widgetThemeMode) {
        WidgetThemeMode.DARK -> true
        WidgetThemeMode.LIGHT -> false
        WidgetThemeMode.SYSTEM, WidgetThemeMode.APP -> systemDark
    }
    val previewScheme = if (widgetColorSource == WidgetColorSource.CUSTOM_PALETTE) {
        widgetPalette.colorScheme(previewDark)
    } else {
        MaterialTheme.colorScheme
    }
    val pad = when (widgetDensityScale) {
        WidgetDensityScale.COMPACT -> 10.dp
        WidgetDensityScale.STANDARD -> 14.dp
        WidgetDensityScale.COMFORTABLE -> 18.dp
    }
    val fontScale = when (widgetTextScale) {
        WidgetTextScale.STANDARD -> 1.0f
        WidgetTextScale.LARGE -> 1.12f
    }
    val ratios = remember { listOf("4×2" to (4f / 3f), "2×2" to 1f, "4×4" to (3f / 4f)) }
    var selectedLabel by remember { mutableStateOf("2×2") }
    val selectedRatio = ratios.firstOrNull { it.first == selectedLabel }?.second ?: 1f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EqualAreaAspectFrame(
            aspectRatio = selectedRatio,
            targetAreaDpSquared = 16_900f,
            stageSize = 164.dp,
            cornerRadius = 22.dp,
            containerColor = previewScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Text(
                        text = selectedLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = previewScheme.primary,
                    )
                    if (widgetShowActions) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = previewScheme.primaryContainer,
                        ) {
                            Text(
                                text = "✓",
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = previewScheme.onPrimaryContainer,
                            )
                        }
                    }
                }
                Text(
                    text = "3 / 4",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = MaterialTheme.typography.titleLarge.fontSize * fontScale,
                    ),
                    color = previewScheme.onSurface,
                )
                LinearProgressIndicator(
                    progress = { 0.75f },
                    modifier = Modifier.fillMaxWidth(),
                    color = previewScheme.primary,
                    trackColor = previewScheme.surfaceContainerHighest,
                )
            }
        }
        SlidingThumbSegmentedControl(
            options = ratios,
            selected = ratios.firstOrNull { it.first == selectedLabel } ?: ratios[1],
            onSelect = { (label, _) -> selectedLabel = label },
            modifier = Modifier.width(240.dp),
            height = 40.dp,
        ) { (label, ratio), _ ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                EqualAreaRatioGlyph(aspectRatio = ratio)
                Text(text = label, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun EqualAreaRatioGlyph(aspectRatio: Float) {
    val size = com.driezy.medlog.ui.components.expressive.EqualAreaAspectMath.computeSize(
        aspectRatio = aspectRatio,
        targetArea = 144f,
    )
    val strokeColor = LocalContentColor.current
    androidx.compose.foundation.Canvas(modifier = Modifier.size(16.dp)) {
        val w = size.width.dp.toPx().coerceAtMost(this.size.width - 2f)
        val h = size.height.dp.toPx().coerceAtMost(this.size.height - 2f)
        drawRoundRect(
            color = strokeColor,
            topLeft = androidx.compose.ui.geometry.Offset((this.size.width - w) / 2f, (this.size.height - h) / 2f),
            size = androidx.compose.ui.geometry.Size(w, h),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx()),
        )
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun <T> WidgetChoiceSection(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelected: (T) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        if (options.size in 2..3) {
            SlidingThumbSegmentedControl(
                options = options,
                selected = options.firstOrNull { it.first == selected } ?: options.first(),
                onSelect = { (value, _) -> onSelected(value) },
                height = 40.dp,
            ) { (_, label), _ ->
                Text(label, style = MaterialTheme.typography.labelMedium)
            }
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                options.forEach { (value, label) ->
                    FilterChip(
                        selected = value == selected,
                        onClick = { onSelected(value) },
                        label = { Text(label) },
                    )
                }
            }
        }
    }
}
