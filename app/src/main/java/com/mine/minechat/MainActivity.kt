package com.mine.minechat

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.designsystem.theme.style.LocalMaterialConfig
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.MaterialConfig
import com.mine.minechat.core.designsystem.theme.style.MaterialConfigCodec
import com.mine.minechat.core.designsystem.theme.style.rememberSurfaceEngine
import com.mine.minechat.feature.chat.ChatSessionNavigator
import com.mine.minechat.feature.logcat.CrashFallbackScreen
import com.mine.minechat.feature.logcat.CrashReportStore
import com.mine.minechat.navigation.AppNavHost
import com.mine.minechat.navigation.AppSnackbarRoot
import com.mine.minechat.navigation.SelectionRepairEffect
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.koin.android.ext.android.getKoin

class MainActivity : ComponentActivity() {

    // 通知深链待办会话 id（minechat://chat/{sid}）：交导航壳消费后置空；读写全在主线程
    private val deepLinkSessionId = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // 静态启动屏交接（必须先于 super.onCreate）
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // 冷启动即被通知点开：Intent 在 onCreate 就有值，首帧即落目标会话
        handleDeepLink(intent)
        val koin = getKoin()
        val settingsRepository: SettingsRepository = koin.get(SettingsRepository::class)
        val crashStore: CrashReportStore = koin.get(CrashReportStore::class)
        // 上次会话崩溃收场 → 本次启动进崩溃兜底页；清标记 recreate 后回正常导航
        val showCrashFallback = crashStore.hasCrashMarker()
        setContent {
            // initialValue = 同步镜像快照：首帧即真主题，不闪切
            val themeSettings by settingsRepository.themeSettings.collectAsStateWithLifecycle(
                initialValue = settingsRepository.themeSettingsSnapshot(),
            )
            val darkTheme = when (themeSettings.colorMode) {
                ColorMode.System -> isSystemInDarkTheme()
                ColorMode.Light -> false
                ColorMode.Dark -> true
            }
            // 状态栏/导航条图标黑白跟随「应用内」深浅色；SideEffect 随重组实时翻转，切色即生效
            val window = window
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            // 滚动回弹开关（同步快照 ⇒ 首帧即真值，不闪）
            val effectSettings by settingsRepository.effectSettings.collectAsStateWithLifecycle(
                initialValue = settingsRepository.effectSettingsSnapshot(),
            )
            MineChatTheme(
                themeId = themeSettings.themeId,
                darkTheme = darkTheme,
                dynamicColor = themeSettings.dynamicColor,
                customThemes = themeSettings.customThemes,
                scrollBounce = effectSettings.scrollBounce,
            ) {
                // 材质配置（P5）：DataStore JSON → 解码 → 全树广播；改完即时生效
                val materialConfigJson by settingsRepository.materialConfig.collectAsStateWithLifecycle(initialValue = "")
                val materialConfig = remember(materialConfigJson) {
                    if (materialConfigJson.isBlank()) MaterialConfig() else MaterialConfigCodec.decode(materialConfigJson)
                }
                CompositionLocalProvider(LocalMaterialConfig provides materialConfig) {
                    // 根层引擎（正规化）：全树带配置的派发底座（玻璃关）；聊天页自带玻璃闸引擎覆盖
                    CompositionLocalProvider(LocalSurfaceEngine provides rememberSurfaceEngine(glassEnabled = false)) {
                        // TTFD 信号：首内容帧提交后再报 reportFullyDrawn，全程只报一次
                        LaunchedEffect(Unit) {
                            withFrameNanos { }
                            reportFullyDrawn()
                        }
                        // 提示条全局单宿主（详见 AppSnackbarRoot）
                        AppSnackbarRoot {
                            SelectionRepairEffect()   // 选中助手悬空自愈（库被清/助手重建后配置各面全空）
                            if (showCrashFallback) {
                                CrashFallbackScreen(
                                    onEnterApp = {
                                        crashStore.clearCrashMarker()
                                        recreate()
                                    },
                                )
                            } else {
                                AppNavHost(
                                    deepLinkSessionId = deepLinkSessionId.value,
                                    onDeepLinkConsumed = { deepLinkSessionId.value = null },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 栈顶时收到新 Intent（通知点击回跳）：Activity 不重建，在飞生成与 UI 状态全保留
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    // 解析 minechat://chat/{sid}：scheme/host/末段任一不符即忽略（Intent 对外可构造，须校验）
    private fun handleDeepLink(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val data = intent.data ?: return
        if (data.scheme != ChatSessionNavigator.SCHEME || data.host != ChatSessionNavigator.HOST) return
        deepLinkSessionId.value = data.lastPathSegment?.takeIf { it.isNotBlank() } ?: return
    }
}