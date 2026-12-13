package com.mine.mio

import android.app.UiModeManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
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
import androidx.lifecycle.lifecycleScope
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.model.ColorMode
import kotlinx.coroutines.launch
import com.mine.mio.core.browser.BrowserSession
import com.mine.mio.core.domain.repository.ClientActivityRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.designsystem.component.LocalColdStartReady
import com.mine.mio.core.designsystem.diagnostics.WindowFrameMetricsProbe
import java.util.concurrent.atomic.AtomicBoolean
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.rememberMioStyleKit
import com.mine.mio.core.designsystem.theme.style.rememberSurfaceEngine
import com.mine.mio.feature.chat.ChatSessionNavigator
import com.mine.mio.feature.logcat.CrashFallbackScreen
import com.mine.mio.feature.logcat.CrashReportStore
import com.mine.mio.feature.pets.inapp.InAppPetHost
import com.mine.mio.feature.pets.runtime.PetForegroundTracker
import com.mine.mio.navigation.AppNavHost
import com.mine.mio.navigation.AppSnackbarRoot
import com.mine.mio.navigation.SelectionRepairEffect
import com.mine.mio.core.designsystem.theme.MioTheme
import org.koin.android.ext.android.getKoin
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {
    private val browser: BrowserSession by inject()
    private val petForeground: PetForegroundTracker by inject()

    // 通知深链待办会话 id（mio://chat/{sid}）：交导航壳消费后置空；读写全在主线程
    private val deepLinkSessionId = mutableStateOf<String?>(null)
    private val coldStartReady = AtomicBoolean(false)
    private val coldStartReadyState = mutableStateOf(false)
    private val fullyDrawnReported = AtomicBoolean(false)
    private var frameMetricsProbe: WindowFrameMetricsProbe? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // 启动屏交接（必须先于 super.onCreate）：保持启动屏直到首内容帧就绪（硬上限 600ms 防阻塞），
        // 避免冷启动前 1–2 帧露出空白聊天底再闪出内容；就绪后零渐隐直接切入内容帧。
        val splashDeadline = SystemClock.uptimeMillis() + COLD_START_SPLASH_MAX_MS
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition {
            !coldStartReady.get() && SystemClock.uptimeMillis() < splashDeadline
        }
        splashScreen.setOnExitAnimationListener { splashViewProvider ->
            splashViewProvider.remove()
        }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        frameMetricsProbe = WindowFrameMetricsProbe(window).also { it.attach() }
        // 冷启动即被通知点开：Intent 在 onCreate 就有值，首帧即落目标会话
        handleDeepLink(intent)
        val koin = getKoin()
        val settingsRepository: SettingsRepository = koin.get(SettingsRepository::class)
        val crashStore: CrashReportStore = koin.get(CrashReportStore::class)
        // 上次会话崩溃收场 → 本次启动进崩溃兜底页；清标记 recreate 后回正常导航
        val showCrashFallback = crashStore.hasCrashMarker()
        if (showCrashFallback) {
            coldStartReady.set(true)
            coldStartReadyState.value = true
        }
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
            // Android 12+（API 31+）应用级深浅色同步：通知系统按 Mio 自身设置渲染下次冷启动的黑白动态启动屏；
            // AndroidManifest 已声明 configChanges="uiMode"，切换时不重建 Activity、保留 360ms 配色渐变。
            LaunchedEffect(themeSettings.colorMode) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val target = when (themeSettings.colorMode) {
                        ColorMode.Dark -> UiModeManager.MODE_NIGHT_YES
                        ColorMode.Light -> UiModeManager.MODE_NIGHT_NO
                        ColorMode.System -> UiModeManager.MODE_NIGHT_AUTO
                    }
                    getSystemService(UiModeManager::class.java)?.setApplicationNightMode(target)
                }
            }
            // 状态栏/导航条图标黑白跟随「应用内」深浅色；SideEffect 随重组实时翻转，切色即生效
            val window = window
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            // 滚动回弹开关与骨相/面料配置（同步快照 ⇒ 首帧即真值，不闪）
            val effectSettings by settingsRepository.effectSettings.collectAsStateWithLifecycle(
                initialValue = settingsRepository.effectSettingsSnapshot(),
            )
            val styleKit = rememberMioStyleKit(
                styleKitId = effectSettings.styleKitId,
                pageLayoutMode = effectSettings.pageLayoutMode,
            )
            MioTheme(
                themeId = themeSettings.themeId,
                darkTheme = darkTheme,
                dynamicColor = themeSettings.dynamicColor,
                customThemes = themeSettings.customThemes,
                scrollBounce = effectSettings.scrollBounce,
                styleKit = styleKit,
            ) {
                // 根层注入：三层正交表面引擎（面料 × 骨相拓扑）与冷启动首帧就绪回调
                val markColdStartReady = remember {
                    {
                        if (coldStartReady.compareAndSet(false, true)) {
                            coldStartReadyState.value = true
                        }
                    }
                }
                CompositionLocalProvider(
                    LocalSurfaceEngine provides rememberSurfaceEngine(effectSettings.activeSurfacePack(), styleKit),
                    LocalColdStartReady provides markColdStartReady,
                ) {
                    // TTFD 官方对齐：等冷启首内容帧就绪（或 600ms 兜底）并提交后再报 reportFullyDrawn，同时释放后台杂活闸门
                    LaunchedEffect(coldStartReadyState.value) {
                        if (!coldStartReadyState.value) {
                            kotlinx.coroutines.delay(COLD_START_SPLASH_MAX_MS)
                        }
                        withFrameNanos { }
                        if (fullyDrawnReported.compareAndSet(false, true)) {
                            reportFullyDrawn()
                            (application as? MioApp)?.notifyFirstFrameDrawn()
                        }
                    }
                    // 提示条全局单宿主（详见 AppSnackbarRoot）；形态浮层宿主已下沉至页面级 NavEntry（NavForegroundDecorator）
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
                            InAppPetHost {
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

    override fun onStart() {
        super.onStart()
        browser.setForeground(this, true)
        petForeground.onStart()
        com.mine.mio.infra.MioDaemonService.ensureRunningIfNeeded(this)
        lifecycleScope.launch {
            runCatching { getKoin().get<ClientActivityRepository>().recordForegroundDay() }
        }
    }

    override fun onResume() {
        super.onResume()
        petForeground.onResume()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        petForeground.onWindowFocusChanged(hasFocus)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        petForeground.onUserLeaveHint()
    }

    override fun onStop() {
        petForeground.onStop()
        browser.setForeground(this, false)
        super.onStop()
    }

    override fun onDestroy() {
        frameMetricsProbe?.detach()
        frameMetricsProbe = null
        browser.destroy(this)
        super.onDestroy()
    }

    // 栈顶时收到新 Intent（通知点击回跳）：Activity 不重建，在飞生成与 UI 状态全保留
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    // 解析 mio://chat/{sid} 与 mio://mcp-oauth/callback（Intent 对外可构造，须校验）
    private fun handleDeepLink(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val data = intent.data ?: return
        if (data.scheme == McpOAuthCoordinator.CALLBACK_SCHEME && data.host == McpOAuthCoordinator.CALLBACK_HOST) {
            val uriString = data.toString()
            lifecycleScope.launch {
                getKoin().get<MioApi>().tools.mcpOAuth.handleCallback(uriString)
            }
            return
        }
        if (data.scheme != ChatSessionNavigator.SCHEME || data.host != ChatSessionNavigator.HOST) return
        deepLinkSessionId.value = data.lastPathSegment?.takeIf { it.isNotBlank() } ?: return
    }

    companion object {
        private const val COLD_START_SPLASH_MAX_MS = 600L
    }
}
