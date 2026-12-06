package com.driezy.medlog.ui

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driezy.medlog.R
import com.driezy.medlog.data.repository.ThemeMode
import com.driezy.medlog.ui.theme.MedLogTheme
import com.driezy.medlog.ui.theme.ThemePalette
import com.driezy.medlog.ui.theme.applyMedLogSystemBars
import dagger.hilt.android.AndroidEntryPoint

/** 从快捷方式 / 通知触发"立即添加"流程时使用的 intent action */
const val ACTION_ADD_MEDICATION = "com.driezy.medlog.ADD_MEDICATION"

/** 应用入口 Intent 契约（SSOT）：统一管理快捷方式/深链 action、extra 与解析。 */
object AppIntentContract {
    const val ACTION_ADD_MEDICATION = com.driezy.medlog.ui.ACTION_ADD_MEDICATION
    const val EXTRA_NAVIGATE_TO = "navigate_to"
    const val DESTINATION_HISTORY = "history"
    const val SHORTCUT_ID_HISTORY = "history_shortcut"

    fun parse(intent: Intent?): AppNavigationIntent? {
        if (intent == null) return null
        return when {
            intent.action == ACTION_ADD_MEDICATION -> AppNavigationIntent.OpenAddMedication
            intent.getStringExtra(EXTRA_NAVIGATE_TO) == DESTINATION_HISTORY -> AppNavigationIntent.OpenHistory
            else -> null
        }
    }
}

sealed interface AppNavigationIntent {
    data object OpenAddMedication : AppNavigationIntent
    data object OpenHistory : AppNavigationIntent
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val appViewModel: MedLogAppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // 仅在首次创建时消费启动 Intent，避免旋转/重建重复触发导航
        if (savedInstanceState == null) {
            handleLaunchIntent(intent)
        }

        setContent {
            // 观察主题设置（与 MedLogApp 共享同一个 ViewModel 实例）
            val prefs by appViewModel.featureFlags.collectAsStateWithLifecycle()

            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (prefs.themeMode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> systemDark
            }

            SideEffect {
                applyMedLogSystemBars(darkTheme)
            }

            MedLogTheme(
                darkTheme = darkTheme,
                dynamicColor = prefs.useDynamicColor,
                palette = ThemePalette.fromStoredName(prefs.themePaletteName),
                fontMode = prefs.fontMode,
                appTextScale = prefs.appTextScale,
                uiDensityScale = prefs.uiDensityScale,
            ) {
                MedLogApp()
            }
        }

        // 更新动态快捷方式
        registerDynamicShortcuts()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        val navIntent = AppIntentContract.parse(intent) ?: return
        if (navIntent == AppNavigationIntent.OpenHistory) {
            getSystemService(ShortcutManager::class.java)
                ?.reportShortcutUsed(AppIntentContract.SHORTCUT_ID_HISTORY)
        }
        appViewModel.onNavigationIntent(navIntent)
    }

    /** 注册/刷新动态快捷方式 */
    private fun registerDynamicShortcuts() {
        val sm = getSystemService(ShortcutManager::class.java) ?: return

        val historyShortcut = ShortcutInfo.Builder(this, AppIntentContract.SHORTCUT_ID_HISTORY)
            .setShortLabel(getString(R.string.shortcut_history_short))
            .setLongLabel(getString(R.string.shortcut_history_long))
            .setIcon(Icon.createWithResource(this, R.drawable.ic_shortcut_today))
            .setIntent(
                Intent(this, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    putExtra(AppIntentContract.EXTRA_NAVIGATE_TO, AppIntentContract.DESTINATION_HISTORY)
                },
            )
            .build()

        sm.dynamicShortcuts = listOf(historyShortcut)
    }
}
