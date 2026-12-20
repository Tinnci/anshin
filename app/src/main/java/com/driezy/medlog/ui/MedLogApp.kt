package com.driezy.medlog.ui

import android.content.Intent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.driezy.medlog.R
import com.driezy.medlog.capability.update.model.AppUpdateState
import com.driezy.medlog.capability.update.model.isApkAssetUrl
import com.driezy.medlog.capability.update.ui.AppUpdateDialog
import com.driezy.medlog.capability.update.ui.WhatsNewCarouselSheet
import com.driezy.medlog.feature.health.HealthScreen
import com.driezy.medlog.feature.health.symptom.SymptomDiaryScreen
import com.driezy.medlog.feature.history.HistoryScreen
import com.driezy.medlog.feature.medications.catalog.DrugsScreen
import com.driezy.medlog.feature.medications.detail.MedicationDetailScreen
import com.driezy.medlog.feature.medications.editor.AddMedicationScreen
import com.driezy.medlog.feature.medications.home.HomeScreen
import com.driezy.medlog.feature.onboarding.WelcomeScreen
import com.driezy.medlog.feature.settings.AppearanceSettingsScreen
import com.driezy.medlog.feature.settings.Bpx1DeviceSettingsScreen
import com.driezy.medlog.feature.settings.CloudApiSettingsScreen
import com.driezy.medlog.feature.settings.DataSettingsScreen
import com.driezy.medlog.feature.settings.IntelligenceSettingsScreen
import com.driezy.medlog.feature.settings.ModuleSettingsScreen
import com.driezy.medlog.feature.settings.ReminderSettingsScreen
import com.driezy.medlog.feature.settings.SettingsScreen
import com.driezy.medlog.feature.settings.WidgetSettingsScreen
import com.driezy.medlog.ui.components.expressive.GuidedTourSheet
import com.driezy.medlog.ui.navigation.MedLogNavigationWrapper
import com.driezy.medlog.ui.navigation.Route
import com.driezy.medlog.ui.navigation.TOP_LEVEL_DESTINATIONS
import com.driezy.medlog.ui.navigation.TopLevelDestination
import com.driezy.medlog.ui.util.CollectUiEffects
import com.driezy.medlog.ui.util.MedLogHapticEffect
import com.driezy.medlog.ui.util.medicationNameLanguage
import com.driezy.medlog.ui.util.rememberDrugCategoryLabels
import com.driezy.medlog.ui.util.rememberMedLogHaptics
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MedLogApp() {
    val appViewModel: MedLogAppViewModel = hiltViewModel()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, appViewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> appViewModel.setAppForegroundActive(true)
                Lifecycle.Event.ON_STOP -> appViewModel.setAppForegroundActive(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            appViewModel.setAppForegroundActive(false)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    val startDestState by appViewModel.startDestination.collectAsStateWithLifecycle()
    // DataStore 加载期间显示居中加载指示器；捕获到本地 val 以消除后续 !! 需求
    val startDest = startDestState ?: run {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LoadingIndicator()
        }
        return
    }

    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val globalSnackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val viewLabel = stringResource(R.string.bpx1_auto_sync_view)
    val performHaptic = rememberMedLogHaptics()

    // 响应快捷方式 / 深链一次性导航事件（消费后不会因配置变更重复触发）
    CollectUiEffects(appViewModel.navigationEvents) { navIntent ->
        when (navIntent) {
            AppNavigationIntent.OpenAddMedication -> navController.navigate(Route.AddMedication())
            AppNavigationIntent.OpenHistory -> navController.navigate(Route.History) {
                launchSingleTop = true
            }
        }
    }

    val navigateToTopLevel: (TopLevelDestination) -> Unit = remember(navController) {
        { dest ->
            navController.navigate(dest.route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    // ── 根据功能开关过滤可见目的地 ─────────────────────────────
    val featureFlags by appViewModel.featureFlags.collectAsStateWithLifecycle()
    val enabledDestinations = remember(featureFlags) {
        TOP_LEVEL_DESTINATIONS.filter { dest ->
            when (dest.route) {
                Route.Diary -> featureFlags.enableSymptomDiary
                Route.Drugs -> featureFlags.enableDrugDatabase
                Route.Health -> featureFlags.enableHealthModule
                else -> true // Home / History / Settings 始终可见
            }
        }
    }
    // Decide whether to show the main navigation wrapper
    // Welcome 屏不展示导航栏
    val isOnWelcome = currentDestination?.hasRoute(Route.Welcome::class) == true
    val showMainNav = !isOnWelcome &&
        (
            currentDestination == null ||
                TOP_LEVEL_DESTINATIONS.any { currentDestination.hasRoute(it.route::class) }
            )

    val pendingBpx1Notice by appViewModel.pendingBpx1Notice.collectAsStateWithLifecycle()
    val isOnHealthTab = currentDestination?.hasRoute(Route.Health::class) == true
    LaunchedEffect(pendingBpx1Notice?.id, isOnHealthTab) {
        val notice = pendingBpx1Notice ?: return@LaunchedEffect
        if (isOnHealthTab) return@LaunchedEffect
        appViewModel.consumeBpx1Notice(notice.id)
        performHaptic(MedLogHapticEffect.CONFIRM)
        val message = resources.getString(
            R.string.bpx1_auto_sync_toast,
            notice.measurement.systolic,
            notice.measurement.diastolic,
            notice.measurement.heartRate,
        )
        val actionLabel = if (featureFlags.enableHealthModule) viewLabel else null
        val result = globalSnackbarHostState.showSnackbar(
            message = message,
            actionLabel = actionLabel,
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed && featureFlags.enableHealthModule) {
            navController.navigate(Route.Health) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (showMainNav) {
            MedLogNavigationWrapper(
                currentDestination = currentDestination,
                navigateToTopLevel = navigateToTopLevel,
                destinations = enabledDestinations,
            ) {
                MedLogNavHost(
                    navController = navController,
                    startDest = startDest,
                    catalogEnabled = featureFlags.enableDrugDatabase,
                    showTcmInCatalog = featureFlags.showTcmInCatalog,
                )
            }
        } else {
            MedLogNavHost(
                navController = navController,
                startDest = startDest,
                catalogEnabled = featureFlags.enableDrugDatabase,
                showTcmInCatalog = featureFlags.showTcmInCatalog,
            )
        }
        SnackbarHost(
            hostState = globalSnackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 80.dp),
        )
    }

    val updateState by appViewModel.updateState.collectAsStateWithLifecycle()
    val updateDownloadState by appViewModel.updateDownloadState.collectAsStateWithLifecycle()
    val showUpdateDialog by appViewModel.showUpdateDialog.collectAsStateWithLifecycle()
    val whatsNewState by appViewModel.whatsNewState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarScope = rememberCoroutineScope()
    val installPermissionMsg = stringResource(R.string.update_install_permission_required)
    val openSettingsLabel = stringResource(R.string.update_action_open_settings)
    val installFailedMsg = stringResource(R.string.update_install_failed)
    val launchInstaller: (String) -> Unit = { apkPath ->
        if (!appViewModel.canRequestPackageInstalls()) {
            snackbarScope.launch {
                val result = globalSnackbarHostState.showSnackbar(
                    message = installPermissionMsg,
                    actionLabel = openSettingsLabel,
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) {
                    runCatching { context.startActivity(appViewModel.createUnknownSourcesSettingsIntent()) }
                }
            }
        } else {
            runCatching { context.startActivity(appViewModel.createInstallIntent(apkPath)) }
                .onFailure {
                    snackbarScope.launch {
                        globalSnackbarHostState.showSnackbar(
                            message = installFailedMsg,
                            duration = SnackbarDuration.Short,
                        )
                    }
                }
        }
    }
    CollectUiEffects(appViewModel.installApkEvents) { apkPath ->
        launchInstaller(apkPath)
    }
    if (showUpdateDialog && updateState is AppUpdateState.UpdateAvailable) {
        val info = (updateState as AppUpdateState.UpdateAvailable).updateInfo
        AppUpdateDialog(
            updateInfo = info,
            downloadState = updateDownloadState,
            onDismiss = appViewModel::dismissUpdateDialog,
            onCancelDownload = appViewModel::cancelUpdateDownload,
            onDownload = {
                val url = info.downloadUrl
                if (isApkAssetUrl(url)) {
                    appViewModel.downloadUpdate(info)
                } else {
                    runCatching {
                        val intent = Intent(Intent.ACTION_VIEW, (url ?: info.releaseUrl).toUri()).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(intent)
                    }
                }
            },
            onInstall = launchInstaller,
            onViewRelease = {
                runCatching {
                    val intent = Intent(Intent.ACTION_VIEW, info.releaseUrl.toUri()).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                }
            },
        )
    } else if (featureFlags.hasSeenWelcome && !featureFlags.hasSeenGuidedTour && !isOnWelcome) {
        GuidedTourSheet(onDismiss = appViewModel::completeGuidedTour)
    } else if (featureFlags.hasSeenWelcome && !isOnWelcome) {
        whatsNewState?.let { currentWhatsNew ->
            val targetNotesUrl = currentWhatsNew.compareUrl
                ?.takeIf { it.isNotBlank() && currentWhatsNew.releaseCount > 1 }
                ?: currentWhatsNew.releaseUrl?.takeIf { it.isNotBlank() }
            WhatsNewCarouselSheet(
                state = currentWhatsNew,
                onDismiss = appViewModel::dismissWhatsNew,
                loadVisualMedia = appViewModel::loadWhatsNewVisualMedia,
                onViewFullNotes = targetNotesUrl?.let { url ->
                    {
                        runCatching {
                            val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                        }
                    }
                },
            )
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun MedLogNavHost(
    navController: androidx.navigation.NavHostController,
    startDest: Route,
    catalogEnabled: Boolean,
    showTcmInCatalog: Boolean = false,
) {
    val motionScheme = MaterialTheme.motionScheme
    val navFadeIn = fadeIn(animationSpec = motionScheme.fastEffectsSpec())
    val navFadeOut = fadeOut(animationSpec = motionScheme.fastEffectsSpec())
    fun materialSharedAxisX(forward: Boolean) = slideInHorizontally(
        animationSpec = motionScheme.defaultSpatialSpec<IntOffset>(),
        initialOffsetX = { width -> if (forward) width else -width / 4 },
    ) + navFadeIn
    fun materialSharedAxisXOut(forward: Boolean) = slideOutHorizontally(
        animationSpec = motionScheme.defaultSpatialSpec<IntOffset>(),
        targetOffsetX = { width -> if (forward) width else -width / 4 },
    ) + navFadeOut

    NavHost(
        navController = navController,
        startDestination = startDest,
        // 顶层 Tab 切换：淡入淡出
        enterTransition = { navFadeIn },
        exitTransition = { navFadeOut },
        // 深层导航：水平滑动
        popEnterTransition = {
            materialSharedAxisX(forward = false)
        },
        popExitTransition = {
            materialSharedAxisXOut(forward = true)
        },
    ) {
        // ── 欢迎引导（首次启动）───────────────────────────
        composable<Route.Welcome>(
            enterTransition = { navFadeIn },
            exitTransition = { navFadeOut },
        ) {
            WelcomeScreen(
                onFinished = {
                    navController.navigate(Route.Home) {
                        popUpTo<Route.Welcome> { inclusive = true }
                    }
                },
            )
        }
        // ── 顶层目的地（Tab 切换：只淡入淡出）──────────────
        composable<Route.Home>(
            enterTransition = { navFadeIn },
            exitTransition = { navFadeOut },
        ) {
            HomeScreen(
                onAddMedication = { navController.navigate(Route.AddMedication()) },
                onMedicationClick = { id -> navController.navigate(Route.MedDetail(id)) },
                onOpenSettings = { navController.navigate(Route.Settings) },
            )
        }
        composable<Route.History>(
            enterTransition = { navFadeIn },
            exitTransition = { navFadeOut },
        ) {
            HistoryScreen(onOpenSettings = { navController.navigate(Route.Settings) })
        }
        composable<Route.MyMedications>(enterTransition = { navFadeIn }, exitTransition = { navFadeOut }) {
            com.driezy.medlog.feature.medications.list.MyMedicationsScreen(
                onAdd = { navController.navigate(Route.AddMedication()) },
                onOpen = { navController.navigate(Route.MedDetail(it)) },
                onCatalog = if (catalogEnabled) ({ navController.navigate(Route.Drugs) }) else null,
                onSettings = { navController.navigate(Route.Settings) },
                showTcm = showTcmInCatalog,
            )
        }
        composable<Route.Drugs>(
            enterTransition = { navFadeIn },
            exitTransition = { navFadeOut },
        ) {
            val language = medicationNameLanguage()
            val categoryLabels = rememberDrugCategoryLabels()
            DrugsScreen(
                onBack = { navController.popBackStack() },
                onAddCustomDrug = { navController.navigate(Route.AddMedication()) },
                onOpenSettings = { navController.navigate(Route.Settings) },
                onDrugSelect = { drug ->
                    val storedPath = if (drug.allPaths.size > 1) drug.allPaths.joinToString("\n") else drug.fullPath
                    navController.navigate(
                        Route.AddMedication(
                            drugName = drug.localizedName(language),
                            drugCategory = categoryLabels.label(drug.category, drug.isTcm),
                            drugFullPath = storedPath,
                            drugIsTcm = drug.isTcm,
                            drugCanonicalName = drug.name,
                        ),
                    )
                },
            )
        }
        composable<Route.Diary>(
            enterTransition = { navFadeIn },
            exitTransition = { navFadeOut },
        ) {
            SymptomDiaryScreen(onOpenSettings = { navController.navigate(Route.Settings) })
        }
        composable<Route.Health>(
            enterTransition = { navFadeIn },
            exitTransition = { navFadeOut },
        ) {
            HealthScreen(
                onOpenSettings = { navController.navigate(Route.Settings) },
                onNavigateToBpx1Settings = { navController.navigate(Route.SettingsBpx1) },
            )
        }
        composable<Route.Settings>(
            enterTransition = { navFadeIn },
            exitTransition = { navFadeOut },
        ) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onNavigateToWelcome = {
                    navController.navigate(Route.Welcome) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = false
                        }
                    }
                },
                onNavigateToAppearanceSettings = { navController.navigate(Route.SettingsAppearance) },
                onNavigateToReminderSettings = { navController.navigate(Route.SettingsReminders) },
                onNavigateToModuleSettings = { navController.navigate(Route.SettingsModules) },
                onNavigateToIntelligenceSettings = { navController.navigate(Route.SettingsIntelligence) },
                onNavigateToBpx1Settings = { navController.navigate(Route.SettingsBpx1) },
                onNavigateToWidgetSettings = { navController.navigate(Route.SettingsWidgets) },
                onNavigateToDataSettings = { navController.navigate(Route.SettingsData) },
            )
        }
        composable<Route.SettingsAppearance>(
            enterTransition = { materialSharedAxisX(forward = true) },
            exitTransition = { navFadeOut },
            popEnterTransition = { materialSharedAxisX(forward = false) },
            popExitTransition = { materialSharedAxisXOut(forward = true) },
        ) {
            AppearanceSettingsScreen(onBack = { navController.popBackStack() })
        }
        composable<Route.SettingsReminders>(
            enterTransition = { materialSharedAxisX(forward = true) },
            exitTransition = { navFadeOut },
            popEnterTransition = { materialSharedAxisX(forward = false) },
            popExitTransition = { materialSharedAxisXOut(forward = true) },
        ) {
            ReminderSettingsScreen(onBack = { navController.popBackStack() })
        }
        composable<Route.SettingsModules>(
            enterTransition = { materialSharedAxisX(forward = true) },
            exitTransition = { navFadeOut },
            popEnterTransition = { materialSharedAxisX(forward = false) },
            popExitTransition = { materialSharedAxisXOut(forward = true) },
        ) {
            ModuleSettingsScreen(onBack = { navController.popBackStack() })
        }
        composable<Route.SettingsIntelligence>(
            enterTransition = { materialSharedAxisX(forward = true) },
            exitTransition = { navFadeOut },
            popEnterTransition = { materialSharedAxisX(forward = false) },
            popExitTransition = { materialSharedAxisXOut(forward = true) },
        ) {
            IntelligenceSettingsScreen(
                onBack = { navController.popBackStack() },
                onNavigateToCloudApiSettings = { navController.navigate(Route.SettingsCloudApi) },
            )
        }
        composable<Route.SettingsCloudApi>(
            enterTransition = { materialSharedAxisX(forward = true) },
            exitTransition = { navFadeOut },
            popEnterTransition = { materialSharedAxisX(forward = false) },
            popExitTransition = { materialSharedAxisXOut(forward = true) },
        ) {
            CloudApiSettingsScreen(onBack = { navController.popBackStack() })
        }
        composable<Route.SettingsBpx1>(
            enterTransition = { materialSharedAxisX(forward = true) },
            exitTransition = { navFadeOut },
            popEnterTransition = { materialSharedAxisX(forward = false) },
            popExitTransition = { materialSharedAxisXOut(forward = true) },
        ) {
            Bpx1DeviceSettingsScreen(onBack = { navController.popBackStack() })
        }
        composable<Route.SettingsWidgets>(
            enterTransition = { materialSharedAxisX(forward = true) },
            exitTransition = { navFadeOut },
            popEnterTransition = { materialSharedAxisX(forward = false) },
            popExitTransition = { materialSharedAxisXOut(forward = true) },
        ) {
            WidgetSettingsScreen(onBack = { navController.popBackStack() })
        }
        composable<Route.SettingsData>(
            enterTransition = { materialSharedAxisX(forward = true) },
            exitTransition = { navFadeOut },
            popEnterTransition = { materialSharedAxisX(forward = false) },
            popExitTransition = { materialSharedAxisXOut(forward = true) },
        ) {
            DataSettingsScreen(
                onBack = { navController.popBackStack() },
                onNavigateToWelcome = {
                    navController.navigate(Route.Welcome) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = false
                        }
                    }
                },
            )
        }
        composable<Route.MedDetail>(
            enterTransition = { materialSharedAxisX(forward = true) },
            exitTransition = { navFadeOut },
            popEnterTransition = { materialSharedAxisX(forward = false) },
            popExitTransition = { materialSharedAxisXOut(forward = true) },
        ) { backStackEntry ->
            val route: Route.MedDetail = backStackEntry.toRoute()
            MedicationDetailScreen(
                medicationId = route.medicationId,
                onBack = { navController.popBackStack() },
                onEdit = { id -> navController.navigate(Route.AddMedication(id)) },
            )
        }
        composable<Route.AddMedication>(
            enterTransition = { materialSharedAxisX(forward = true) },
            exitTransition = { navFadeOut },
            popEnterTransition = { materialSharedAxisX(forward = false) },
            popExitTransition = { materialSharedAxisXOut(forward = true) },
        ) { backStackEntry ->
            val route: Route.AddMedication = backStackEntry.toRoute()
            AddMedicationScreen(
                medicationId = route.medicationId.takeIf { it != -1L },
                drugName = route.drugName.ifEmpty { null },
                drugCategory = route.drugCategory.ifEmpty { null },
                drugFullPath = route.drugFullPath,
                drugIsTcm = route.drugIsTcm,
                drugCanonicalName = route.drugCanonicalName.ifEmpty { null },
                onBack = { navController.popBackStack() },
                onSaved = { navController.popBackStack() },
            )
        }
    }
}
