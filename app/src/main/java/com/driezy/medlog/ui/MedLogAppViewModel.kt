package com.driezy.medlog.ui

import android.content.Intent
import androidx.lifecycle.viewModelScope
import com.driezy.medlog.capability.bpx1.application.Bpx1SyncService
import com.driezy.medlog.capability.update.application.AppUpdateManager
import com.driezy.medlog.capability.update.model.AppUpdateInfo
import com.driezy.medlog.data.repository.SettingsPreferences
import com.driezy.medlog.data.repository.UserPreferencesRepository
import com.driezy.medlog.ui.BaseViewModel
import com.driezy.medlog.ui.navigation.Route
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import java.io.File
import javax.inject.Inject

/**
 * App 壳层 ViewModel。
 * 职责（SRP）：确定 NavHost 的初始目的地 + 全局功能开关 + 前台 BPX1 自动同步生命周期协调。
 */
@HiltViewModel
class MedLogAppViewModel @Inject constructor(
    private val prefsRepository: UserPreferencesRepository,
    private val bpx1SyncService: Bpx1SyncService,
    private val appUpdateManager: AppUpdateManager,
) : BaseViewModel() {

    init {
        safeLaunch {
            val prefs = prefsRepository.settingsFlow.first()
            appUpdateManager.evaluatePostUpdateWhatsNew(hasSeenWelcome = prefs.hasSeenWelcome)
            appUpdateManager.checkSilentlyIfDue()
        }
    }

    private val _navigationEvents = Channel<AppNavigationIntent>(Channel.BUFFERED)
    val navigationEvents: Flow<AppNavigationIntent> = _navigationEvents.receiveAsFlow()

    fun onNavigationIntent(intent: AppNavigationIntent) {
        _navigationEvents.trySend(intent)
    }

    fun completeGuidedTour() {
        safeLaunch { prefsRepository.updateHasSeenGuidedTour(true) }
    }

    fun setAppForegroundActive(active: Boolean) {
        bpx1SyncService.setForegroundActive(active)
    }

    val pendingBpx1Notice = bpx1SyncService.pendingAutoSyncNotice

    fun consumeBpx1Notice(id: Long) {
        bpx1SyncService.consumeAutoSyncNotice(id)
    }
    val updateState = appUpdateManager.updateState
    val updateDownloadState = appUpdateManager.downloadState
    val showUpdateDialog = appUpdateManager.showUpdateDialog
    val whatsNewState = appUpdateManager.whatsNewState
    val installApkEvents: Flow<String> = appUpdateManager.installEvents

    fun dismissUpdateDialog() {
        appUpdateManager.dismissUpdateDialog()
    }

    fun dismissWhatsNew() {
        safeLaunch {
            appUpdateManager.dismissWhatsNew()
        }
    }

    fun downloadUpdate(updateInfo: AppUpdateInfo) {
        appUpdateManager.startDownload(updateInfo)
    }

    fun cancelUpdateDownload() {
        appUpdateManager.cancelDownload()
    }

    fun canRequestPackageInstalls(): Boolean = appUpdateManager.canRequestPackageInstalls()

    fun createUnknownSourcesSettingsIntent(): Intent = appUpdateManager.createUnknownSourcesSettingsIntent()

    fun createInstallIntent(apkPath: String): Intent = appUpdateManager.createInstallIntent(File(apkPath))

    suspend fun loadWhatsNewVisualMedia(
        url: String,
        expectedSha256: String?,
        maxBytes: Long,
        allowNetwork: Boolean,
        allowAnimation: Boolean,
    ): com.driezy.medlog.capability.update.application.DecodedVisualMedia? =
        appUpdateManager.loadWhatsNewVisualMedia(url, expectedSha256, maxBytes, allowNetwork, allowAnimation)

    val startDestination: StateFlow<Route?> = prefsRepository.settingsFlow
        .map { prefs -> if (prefs.hasSeenWelcome) Route.Home else Route.Welcome }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = null,
        )

    /** 全局功能开关（用于动态过滤底部导航目标） */
    val featureFlags: StateFlow<SettingsPreferences> = prefsRepository.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = SettingsPreferences(),
        )
}
