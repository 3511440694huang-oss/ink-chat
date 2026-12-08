package com.ink.chat

import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.view.WindowCompat
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.ink.chat.data.datastore.AppSettings
import com.ink.chat.data.fonts.FontManager
import com.ink.chat.data.repo.SettingsRepository
import com.ink.chat.ui.balance.BalanceScreen
import com.ink.chat.ui.chat.ChatHomeScreen
import com.ink.chat.ui.sessions.SessionsScreen
import com.ink.chat.ui.settings.DiagnosticsScreen
import com.ink.chat.ui.settings.SettingsScreen
import com.ink.chat.ui.study.MistakeBookScreen
import com.ink.chat.ui.theme.InkTheme
import com.ink.chat.ui.theme.THEME_INVERSE
import com.ink.chat.ui.theme.inkFontFamilyOf
import com.ink.chat.util.CrashLogger
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * 单 Activity 入口。
 * M0.5：三页导航（对话 / 会话列表 / 设置），全部无转场动画（纸面六则 · 静止之美）。
 * M4：主题 / 字号 / 行距由设置流实时驱动；启动静默刷新余额与模型列表（§2.1 D2/D3）。
 * 0.9.4：窗口层改用 WindowInsetsControllerCompat（API 35+ 丢弃 statusBarColor 后的正确姿势）；
 *        新增「诊断」页；正常退出写标记（下次启动可判断上一轮是否异常退出）。
 */
class MainActivity : ComponentActivity() {

    private val settingsRepo: SettingsRepository by inject()
    private val fontManager: FontManager by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val settings by settingsRepo.settings.collectAsState(initial = AppSettings())

            // 启动静默刷新：余额 + 模型列表（有 Key 时；失败静默，离线可用）
            LaunchedEffect(Unit) {
                if (settingsRepo.current().apiKeyEnc.isNotBlank()) {
                    launch { settingsRepo.refreshBalance() }
                    launch { settingsRepo.refreshModels() }
                }
            }

            // 窗口层（状态栏 / 导航栏 / 背景）随主题切换
            LaunchedEffect(settings.theme) {
                applyWindowTheme(settings.theme == THEME_INVERSE)
            }

            // 自定义字体（M5.7）：fontId 变更即时重载；加载失败回退系统默认
            val customFont = remember(settings.fontId) {
                fontManager.fileOf(settings.fontId)?.let { inkFontFamilyOf(it) }
            }

            InkTheme(
                theme = settings.theme,
                fontScale = settings.fontScale,
                lineSpacing = settings.lineSpacing,
                fontFamily = customFont,
            ) {
                AppNav()
            }
        }
    }

    override fun onDestroy() {
        // 正常销毁（用户退出 / 任务清理）才写「干净退出」标记；配置变更重建不写
        if (isFinishing) runCatching { CrashLogger.markCleanExit(application) }
        super.onDestroy()
    }

    /**
     * 窗口层配色。
     * - API 34 及以下：statusBarColor / navigationBarColor 仍生效，继续设置；
     * - API 35+：系统强制 edge-to-edge，这两个属性被忽略（弃用），真正决定观感的是
     *   `isAppearanceLightStatusBars`（图标明暗）——统一由 WindowInsetsControllerCompat 控制。
     */
    private fun applyWindowTheme(inverse: Boolean) {
        val color = if (inverse) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        window.setBackgroundDrawable(ColorDrawable(color))
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = color
            window.navigationBarColor = color
        }
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !inverse
        controller.isAppearanceLightNavigationBars = !inverse
    }
}

object Routes {
    const val CHAT = "chat"
    const val SESSIONS = "sessions"
    const val SETTINGS = "settings"
    const val BALANCE = "balance"
    const val STUDY = "study"
    const val DIAGNOSTICS = "diagnostics"
}

@Composable
fun AppNav() {
    val nav = rememberNavController()
    NavHost(
        navController = nav,
        startDestination = Routes.CHAT,
        enterTransition = { EnterTransition.None },
        exitTransition = { ExitTransition.None },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { ExitTransition.None }
    ) {
        composable(Routes.CHAT) {
            ChatHomeScreen(
                onOpenSessions = { nav.navigate(Routes.SESSIONS) },
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                onOpenStudy = { nav.navigate(Routes.STUDY) }
            )
        }
        composable(Routes.SESSIONS) {
            SessionsScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = { nav.popBackStack() },
                onOpenBalance = { nav.navigate(Routes.BALANCE) },
                onOpenDiagnostics = { nav.navigate(Routes.DIAGNOSTICS) }
            )
        }
        composable(Routes.BALANCE) {
            BalanceScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.STUDY) {
            MistakeBookScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.DIAGNOSTICS) {
            DiagnosticsScreen(onBack = { nav.popBackStack() })
        }
    }
}
