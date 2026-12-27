package com.mine.mio

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Display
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
import com.mine.mio.feature.chat.bench.CHAT_BENCH_EXTRA_MODE
import com.mine.mio.feature.chat.bench.ChatBenchHost
import com.mine.mio.feature.logcat.CrashFallbackScreen
import com.mine.mio.feature.logcat.CrashReportStore
import com.mine.mio.feature.pets.inapp.InAppPetHost
import com.mine.mio.feature.pets.runtime.PetForegroundTracker
import com.mine.mio.infra.ColdStartBootstrapCoordinator
import com.mine.mio.infra.GpuShaderWarmupOverlay
import com.mine.mio.infra.resolveSplashKeepOnScreen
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
    private val fullyDrawnReportedState = mutableStateOf(false)
    private var frameMetricsProbe: WindowFrameMetricsProbe? = null
    private var appliedRefreshDisplayId: Int = Display.INVALID_DISPLAY

    override fun onCreate(savedInstanceState: Bundle?) {
        // 启动屏交接（必须先于 super.onCreate）：保持启动屏直到首内容帧与冷启动预热均就绪
        // （热启硬上限 600ms / 冷启硬上限 1200ms 防阻塞），就绪后零渐隐直接切入内容帧。
        val mioApp = application as? MioApp
        mioApp?.ensureUiPreheatStarted()
        val bootstrapDecision = mioApp?.bootstrapDecision
        val splashBudgetMs = bootstrapDecision?.splashMaxBudgetMs
            ?: ColdStartBootstrapCoordinator.WARM_SPLASH_MAX_MS
        val splashDeadline = SystemClock.uptimeMillis() + splashBudgetMs
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition {
            resolveSplashKeepOnScreen(
                coldStartReady = coldStartReady.get(),
                nonDrawPrepReady = mioApp?.isColdNonDrawPrepReady() ?: true,
                nowMs = SystemClock.uptimeMillis(),
                deadlineMs = splashDeadline,
            )
        }
        splashScreen.setOnExitAnimationListener { splashViewProvider ->
            splashViewProvider.remove()
        }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        applyPreferredHighRefreshDisplayModeIfNeeded()
        frameMetricsProbe = WindowFrameMetricsProbe(window).also { it.attach() }
        // 冷启动即被通知点开：Intent 在 onCreate 就有值，首帧即落目标会话
        handleDeepLink(intent)
        val koin = getKoin()
        val settingsRepository: SettingsRepository = koin.get(SettingsRepository::class)
        val crashStore: CrashReportStore = koin.get(CrashReportStore::class)
        // 上次会话崩溃收场 → 本次启动进崩溃兜底页；清标记 recreate 后回正常导航
        val showCrashFallback = crashStore.hasCrashMarker()
        val benchMode = resolveBenchMode(intent)
        if (showCrashFallback || benchMode != null) {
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
            val styleKit = rememberMioStyleKit(styleKitId = effectSettings.styleKitId)
            val activeSurfacePack = effectSettings.activeSurfacePack()
            MioTheme(
                themeId = themeSettings.themeId,
                darkTheme = darkTheme,
                dynamicColor = themeSettings.dynamicColor,
                customThemes = themeSettings.customThemes,
                scrollBounce = effectSettings.scrollBounce,
                styleKit = styleKit,
                surfacePack = activeSurfacePack,
            ) {
                // 根层注入：三层正交表面引擎（面料 × 骨相拓扑）与冷启动首帧就绪回调
                val markColdStartReady = remember {
                    {
                        if (coldStartReady.compareAndSet(false, true)) {
                            coldStartReadyState.value = true
                        }
                    }
                }
                val safeUriHandler = remember { SafeAndroidUriHandler(this@MainActivity) }
                CompositionLocalProvider(
                    LocalSurfaceEngine provides rememberSurfaceEngine(activeSurfacePack, styleKit),
                    LocalColdStartReady provides markColdStartReady,
                    LocalUriHandler provides safeUriHandler,
                ) {
                    var gpuWarmupPending by remember {
                        mutableStateOf(
                            (mioApp?.needsGpuShaderWarmup() ?: (bootstrapDecision?.needsColdBootstrap == true)) &&
                                !showCrashFallback &&
                                benchMode == null,
                        )
                    }
                    // TTFD 官方对齐：等冷启首内容帧与冷启动预热就绪（或预算上限兜底）并提交后再报 reportFullyDrawn，同时释放后台杂活闸门
                    LaunchedEffect(coldStartReadyState.value) {
                        if (!coldStartReadyState.value) {
                            val remainingMs = (splashDeadline - SystemClock.uptimeMillis()).coerceAtLeast(0L)
                            kotlinx.coroutines.delay(remainingMs)
                        }
                        val remainingPrepMs = (splashDeadline - SystemClock.uptimeMillis()).coerceAtLeast(0L)
                        if (remainingPrepMs > 0L) {
                            withTimeoutOrNull(remainingPrepMs) {
                                mioApp?.awaitColdNonDrawPrep()
                            }
                        }
                        withFrameNanos { }
                        if (fullyDrawnReported.compareAndSet(false, true)) {
                            fullyDrawnReportedState.value = true
                            reportFullyDrawn()
                            mioApp?.notifyFirstFrameDrawn()
                        }
                    }
                    // 提示条全局单宿主（详见 AppSnackbarRoot）；形态浮层宿主已下沉至页面级 NavEntry（NavForegroundDecorator）
                    AppSnackbarRoot {
                        SelectionRepairEffect()   // 选中助手悬空自愈（库被清/助手重建后配置各面全空）
                        if (benchMode != null) {
                            ChatBenchHost(mode = benchMode)
                        } else if (showCrashFallback) {
                            CrashFallbackScreen(
                                onEnterApp = {
                                    crashStore.clearCrashMarker()
                                    recreate()
                                },
                            )
                        } else {
                            LaunchedEffect(Unit) {
                                kotlinx.coroutines.delay(ColdStartBootstrapCoordinator.STABILITY_WINDOW_MS)
                                withContext(Dispatchers.IO) {
                                    koin.get<ColdStartBootstrapCoordinator>().markStableSession()
                                }
                            }
                            InAppPetHost {
                                AppNavHost(
                                    deepLinkSessionId = deepLinkSessionId.value,
                                    onDeepLinkConsumed = { deepLinkSessionId.value = null },
                                )
                            }
                            val gpuWarmupActive = gpuWarmupPending && fullyDrawnReportedState.value
                            GpuShaderWarmupOverlay(
                                active = gpuWarmupActive,
                                onCompleted = {
                                    gpuWarmupPending = false
                                    lifecycleScope.launch(Dispatchers.IO) {
                                        val env = mioApp?.bootstrapEnv
                                            ?: ColdStartBootstrapCoordinator.currentEnvFingerprint(applicationContext)
                                        koin.get<ColdStartBootstrapCoordinator>()
                                            .commitBootstrapComplete(cacheDir, env)
                                        mioApp?.markColdBootstrapCommitted()
                                    }
                                },
                            )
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
            try {
                getKoin().get<ClientActivityRepository>().recordForegroundDay()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w("MainActivity", "记录前台活跃天数失败", e)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyPreferredHighRefreshDisplayModeIfNeeded()
        petForeground.onResume()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyPreferredHighRefreshDisplayModeIfNeeded()
        }
        petForeground.onWindowFocusChanged(hasFocus)
    }

    /**
     * 仅在明确确认硬件不支持 ARR（API < 36，或 API 36+ `hasArrSupport() == false`）的面板上，
     * 请求窗口偏好高刷率 `preferredRefreshRate`（遵守 Android 官方 Frame Rate Guide，避免强锁
     * `preferredDisplayModeId` 引起模式切换掉帧与 LTPO 功耗回退），并按 displayId 去重减少 Binder IPC。
     */
    private fun applyPreferredHighRefreshDisplayModeIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        } ?: return
        val platformArrActive =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && activeDisplay.hasArrSupport()
        if (platformArrActive) return
        val displayId = activeDisplay.displayId
        if (appliedRefreshDisplayId == displayId && window.attributes.preferredRefreshRate > HIGH_REFRESH_THRESHOLD_HZ) {
            return
        }
        val currentMode = activeDisplay.mode ?: return
        val bestRate = activeDisplay.supportedModes
            .asSequence()
            .filter {
                it.physicalWidth == currentMode.physicalWidth &&
                    it.physicalHeight == currentMode.physicalHeight
            }
            .maxOfOrNull { it.refreshRate }
            ?: return
        appliedRefreshDisplayId = displayId
        if (bestRate > HIGH_REFRESH_THRESHOLD_HZ &&
            window.attributes.preferredRefreshRate != bestRate
        ) {
            window.attributes = window.attributes.apply {
                preferredRefreshRate = bestRate
            }
        }
    }

    private fun resolveBenchMode(intent: Intent?): String? {
        val eligible = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0 ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && applicationInfo.isProfileable) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && applicationInfo.isProfileableByShell)
        if (!eligible) return null
        return intent?.getStringExtra(CHAT_BENCH_EXTRA_MODE)?.takeIf { it.isNotBlank() }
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
                try {
                    getKoin().get<MioApi>().tools.mcpOAuth.handleCallback(uriString)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w("MainActivity", "处理 MCP OAuth 深链回调失败", e)
                }
            }
            return
        }
        if (data.scheme != ChatSessionNavigator.SCHEME || data.host != ChatSessionNavigator.HOST) return
        deepLinkSessionId.value = data.lastPathSegment?.takeIf { it.isNotBlank() } ?: return
    }

    companion object {
        private const val HIGH_REFRESH_THRESHOLD_HZ = 60.5f
    }
}

private val ALLOWED_ROOT_URI_SCHEMES = setOf("http", "https", "mailto")

internal fun isAllowedExternalUri(rawUri: String): Boolean {
    val trimmed = rawUri.trim()
    if (trimmed.isEmpty() || trimmed.any { it.code < 0x20 || it.code == 0x7F }) return false
    val colon = trimmed.indexOf(':')
    if (colon <= 0) return false
    val scheme = trimmed.substring(0, colon).lowercase()
    if (scheme !in ALLOWED_ROOT_URI_SCHEMES) return false
    return when (scheme) {
        "http", "https" -> {
            if (!trimmed.regionMatches(colon, "://", 0, 3)) return false
            val afterScheme = trimmed.substring(colon + 3)
            val authorityEnd = afterScheme.indexOfAny(charArrayOf('/', '?', '#')).let {
                if (it < 0) afterScheme.length else it
            }
            val authority = afterScheme.substring(0, authorityEnd)
            if (authority.isEmpty() || authority.any(Char::isWhitespace)) return false
            val host = authority.substringAfterLast('@').let { hp ->
                if (hp.startsWith("[")) hp.substringBefore(']') + "]" else hp.substringBefore(':')
            }
            host.isNotBlank() && host != "[]"
        }
        "mailto" -> {
            val rest = trimmed.substring(colon + 1).trim()
            rest.isNotEmpty() && !rest.startsWith("//")
        }
        else -> false
    }
}

private class SafeAndroidUriHandler(private val context: Context) : UriHandler {
    override fun openUri(uri: String) {
        val trimmed = uri.trim()
        if (!isAllowedExternalUri(trimmed)) {
            MineLog.w("SafeUriHandler", "拦截非法或不受支持的外部链接：$trimmed")
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            MineLog.w("SafeUriHandler", "打开外部链接失败（$trimmed）：${e.message}")
        }
    }
}
