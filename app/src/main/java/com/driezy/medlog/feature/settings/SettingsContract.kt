package com.driezy.medlog.feature.settings

import android.net.Uri
import com.driezy.medlog.capability.ai.CloudAiEndpointPreset
import com.driezy.medlog.data.model.RoutineTime
import com.driezy.medlog.data.model.RoutineTimeSlot
import com.driezy.medlog.data.repository.AppTextScale
import com.driezy.medlog.data.repository.CloudAiProvider
import com.driezy.medlog.data.repository.FontMode
import com.driezy.medlog.data.repository.HomeHeroStyle
import com.driezy.medlog.data.repository.OcrModelType
import com.driezy.medlog.data.repository.OpenAiCompatibleCloudAuthMode
import com.driezy.medlog.data.repository.ThemeMode
import com.driezy.medlog.data.repository.UiDensityScale
import com.driezy.medlog.data.repository.WidgetColorSource
import com.driezy.medlog.data.repository.WidgetDensityScale
import com.driezy.medlog.data.repository.WidgetTextScale
import com.driezy.medlog.data.repository.WidgetThemeMode
import com.driezy.medlog.ui.theme.ThemePalette

sealed interface SettingsUiAction {
    sealed interface Appearance : SettingsUiAction
    sealed interface Reminder : SettingsUiAction
    sealed interface Module : SettingsUiAction
    sealed interface Intelligence : SettingsUiAction
    sealed interface Widget : SettingsUiAction
    sealed interface Data : SettingsUiAction

    data class SetThemeMode(val value: ThemeMode) : Appearance
    data class SetDynamicColor(val enabled: Boolean) : Appearance
    data class SetThemePalette(val value: ThemePalette) : Appearance
    data class SetFontMode(val value: FontMode) : Appearance
    data class SetAppTextScale(val value: AppTextScale) : Appearance
    data class SetUiDensityScale(val value: UiDensityScale) : Appearance
    data class SetAutoCollapse(val enabled: Boolean) : Appearance
    data class SetHomeHeroStyle(val value: HomeHeroStyle) : Appearance

    data class SetPersistentReminder(val enabled: Boolean) : Reminder
    data class SetPersistentInterval(val minutes: Int) : Reminder
    data class UpdateRoutineTime(val slot: RoutineTimeSlot, val time: RoutineTime) : Reminder
    data class SetTravelMode(val enabled: Boolean) : Reminder
    data class SetEarlyReminder(val minutes: Int) : Reminder
    data class SetFollowUp(val enabled: Boolean? = null, val delayMinutes: Int? = null, val maxCount: Int? = null) :
        Reminder
    data object PermissionsRecovered : Reminder

    data class SetSymptomDiary(val enabled: Boolean) : Module
    data class SetDrugInteraction(val enabled: Boolean) : Module
    data class SetDrugDatabase(val enabled: Boolean) : Module
    data class SetTcmInCatalog(val enabled: Boolean) : Module
    data class SetHealthModule(val enabled: Boolean) : Module
    data class SetTimePeriodMode(val enabled: Boolean) : Module
    data class UnarchiveMedication(val id: Long) : Module

    data class SetOcrModel(val value: OcrModelType) : Intelligence
    data class SetCloudAi(
        val enabled: Boolean? = null,
        val imageAnalysisEnabled: Boolean? = null,
        val healthInsightsEnabled: Boolean? = null,
        val wifiOnly: Boolean? = null,
        val provider: CloudAiProvider? = null,
        val model: String? = null,
        val mimoBaseUrl: String? = null,
        val anthropicBaseUrl: String? = null,
        val openAiCompatibleBaseUrl: String? = null,
        val openAiCompatibleAuthMode: OpenAiCompatibleCloudAuthMode? = null,
        val openAiCompatibleProviderName: String? = null,
    ) : Intelligence
    data class SaveCloudApiKey(val value: String) : Intelligence
    data class ImportCloudApiKey(val raw: String) : Intelligence
    data object ClearCloudApiKey : Intelligence
    data object RefreshCloudModels : Intelligence
    data class ApplyCloudEndpointPreset(val preset: CloudAiEndpointPreset) : Intelligence
    data object RefreshAiUsage : Intelligence

    data class SetWidgetShowActions(val enabled: Boolean) : Widget
    data class SetWidgetAppearance(
        val themeMode: WidgetThemeMode? = null,
        val colorSource: WidgetColorSource? = null,
        val palette: ThemePalette? = null,
        val densityScale: WidgetDensityScale? = null,
        val textScale: WidgetTextScale? = null,
    ) : Widget

    data object ResetWelcome : Data
    data object ReplayGuidedTour : Data
    data class Backup(val uri: Uri) : Data
    data class Restore(val uri: Uri) : Data
}

/** 类型化的设置页提示消息（DIP：ViewModel 不再依赖 Android Context 解析字符串资源）。 */
sealed interface SettingsUiMessage {
    data object BackupSucceeded : SettingsUiMessage
    data object InvalidBackupFile : SettingsUiMessage
    data class AlreadyUpToDate(val version: String) : SettingsUiMessage
    data class ErrorDetail(val detail: String?) : SettingsUiMessage
}

sealed interface SettingsUiEffect {
    data class Message(val message: SettingsUiMessage) : SettingsUiEffect
    data object RestartApplication : SettingsUiEffect
}
