package com.mine.minechat

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.model.ColorMode
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.feature.chat.ChatSessionNavigator
import com.mine.minechat.feature.logcat.CrashFallbackScreen
import com.mine.minechat.feature.logcat.CrashReportStore
import com.mine.minechat.navigation.AppNavHost
import com.mine.minechat.navigation.AppSnackbarRoot
import com.mine.minechat.navigation.SelectionRepairEffect
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.koin.android.ext.android.getKoin

class MainActivity : ComponentActivity() {

    /**
     * 通知深链待办会话：`minechat://chat/{sid}` 解出的 id，交导航壳消费后置空。
     * 用 [mutableStateOf] 而非 Flow：消费者是组合内的 `LaunchedEffect` 键，读写都在主线程。
     */
    private val deepLinkSessionId = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // 静态启动屏交接（必须先于 super.onCreate）：splash 结束后按 postSplashScreenTheme 换回 Theme.MineChat
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // 冷启动即被通知点开（进程被杀 → 点通知）：Intent 在 onCreate 就有值，首帧即落目标会话
        handleDeepLink(intent)
        val koin = getKoin()
        val settingsRepository: SettingsRepository = koin.get(SettingsRepository::class)
        val crashStore: CrashReportStore = koin.get(CrashReportStore::class)
        // 上次会话以崩溃收场 → 本次启动直接进崩溃兜底调试页（不进正常导航）；
        // 「正常进入应用」清标记后 recreate，重走本判定即回正常导航
        val showCrashFallback = crashStore.hasCrashMarker()
        setContent {
            // initialValue = 同步镜像快照（非默认值）：首帧即真主题，根治「先默认主题 1-2 秒后闪切」
            // （DataStore 异步首读 + 冷启动恢复重会话压主线程，重组排队把闪变窗口拉长，见 ThemeMirror KDoc）
            val themeSettings by settingsRepository.themeSettings.collectAsStateWithLifecycle(
                initialValue = settingsRepository.themeSettingsSnapshot(),
            )
            val darkTheme = when (themeSettings.colorMode) {
                ColorMode.System -> isSystemInDarkTheme()
                ColorMode.Light -> false
                ColorMode.Dark -> true
            }
            // 状态栏/导航条图标黑白跟随「应用内」深浅色（enableEdgeToEdge 默认只看系统 uiMode，
            // 系统深色 + 应用内浅色时白图标落在白界面上不可见）：浅色界面 → 黑图标，深色 → 白图标；
            // SideEffect 随重组实时翻转，设置页切颜色模式立即生效，无需重启
            val window = window
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            // 滚动回弹开关（effectSettings 已由 EffectMirror 提供同步快照 ⇒ 首帧即真值，不闪）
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
                // TTFD 信号：首内容帧 = 聊天页骨架 +
                // 恢复链 pop-in 开始（见 BootstrapService）。reportFullyDrawn 全程只报一次
                // （LaunchedEffect(Unit) 保证）；withFrameNanos 等本帧提交完成后再报，避免「绘制未落屏就报」。
                // 更深的「消息列表恢复完成」信号将来需要时从 feature:chat 拍板再接，当前口径如实 = 首帧。
                LaunchedEffect(Unit) {
                    withFrameNanos { }
                    reportFullyDrawn()
                }
                // 提示条全局单宿主：唯一一份 AppSnackbarState + 唯一宿主，
                // 挂在导航容器之外 ⇒ 参照系恒为整个窗口，换页不重挂（详见 AppSnackbarRoot）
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

    /**
     * 应用已在栈顶时系统交付新的 Intent（通知点击回跳）：standard + SINGLE_TOP 组合即走此路，
     * Activity **不重建** ⇒ 在飞生成与 UI 状态全保留。详见 manifest 的 VIEW 过滤器。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    /**
     * 解析 `minechat://chat/{sid}`。scheme/host/末段任一不符即忽略——该 Intent 对外可构造
     * （BROWSABLE），不校验就等于允许任意串进选中态；校验不通过时什么都不做（保持现状）。
     */
    private fun handleDeepLink(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val data = intent.data ?: return
        if (data.scheme != ChatSessionNavigator.SCHEME || data.host != ChatSessionNavigator.HOST) return
        deepLinkSessionId.value = data.lastPathSegment?.takeIf { it.isNotBlank() } ?: return
    }
}