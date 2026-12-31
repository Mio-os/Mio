package com.mine.mio

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.os.Build
import android.os.StrictMode
import android.util.Log
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.svg.SvgDecoder
import com.mine.mio.core.color.AndroidColorCatalogFacade
import com.mine.mio.core.color.AndroidColorSource
import com.mine.mio.core.designsystem.diagnostics.UiProbeController
import com.mine.mio.core.designsystem.theme.style.DesignSystemMemoryGate
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StyleSystemBootstrap
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks
import com.mine.mio.notify.NotificationAccentColors
import com.mine.mio.notify.resolveNotificationAccentColors
import com.mine.mio.core.domain.debug.HttpCaptureGate
import com.mine.mio.core.domain.repository.ClientActivityRepository
import com.mine.mio.core.domain.repository.DaylightRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.di.appModule
import com.mine.mio.di.backendRouterModule
import com.mine.mio.di.clientStorageModule
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentMemoryGate
import com.mine.mio.feature.logcat.CrashReportStore
import com.mine.mio.feature.logcat.LogcatRecorder
import com.mine.mio.infra.BootstrapEnvFingerprint
import com.mine.mio.infra.BrandIconPreheater
import com.mine.mio.infra.ColdBootstrapDecision
import com.mine.mio.infra.ColdStartBootstrapCoordinator
import com.mine.mio.infra.ColdStartBootstrapStore
import com.mine.mio.infra.CrashGuard
import com.mine.mio.server.LocalNodeServerConfigStore
import com.mine.mio.server.LocalNodeServerControllerImpl
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin

class MioApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val firstFrameDrawn = CompletableDeferred<Unit>()
    private val logSinkQueue = Channel<String>(capacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    @Volatile
    var bootstrapDecision: ColdBootstrapDecision = ColdBootstrapDecision(
        needsColdBootstrap = false,
        reason = null,
        autoHealedCrashLoop = false,
        splashMaxBudgetMs = ColdStartBootstrapCoordinator.WARM_SPLASH_MAX_MS,
    )
        private set

    @Volatile
    var bootstrapEnv: BootstrapEnvFingerprint = BootstrapEnvFingerprint(
        schemaVersion = ColdStartBootstrapCoordinator.BOOTSTRAP_SCHEMA_VERSION,
        versionCode = 0L,
        lastUpdateTime = 0L,
        assetFingerprint = "",
        buildFingerprint = "",
    )
        private set

    val coldPrepReady: AtomicBoolean = AtomicBoolean(true)
    @Volatile
    private var coldPrepGate: CompletableDeferred<Unit> = CompletableDeferred<Unit>().apply { complete(Unit) }
    private val coldBootstrapCommitted = AtomicBoolean(false)
    private val uiPreheatStarted = AtomicBoolean(false)

    fun isColdNonDrawPrepReady(): Boolean = coldPrepReady.get()

    suspend fun awaitColdNonDrawPrep() {
        coldPrepGate.await()
    }

    fun needsGpuShaderWarmup(): Boolean =
        bootstrapDecision.needsColdBootstrap && !coldBootstrapCommitted.get()

    fun markColdBootstrapCommitted() {
        coldBootstrapCommitted.set(true)
    }

    /**
     * 仅在真正拉起 UI（`MainActivity.onCreate`）时按需触发一次品牌 SVG 内存预热，
     * 避免无界面后台唤醒（`MioDaemonService` / `AutomationWakeupReceiver` 等）白白解码 24 枚 UI 位图占用内存。
     */
    fun ensureUiPreheatStarted() {
        if (!uiPreheatStarted.compareAndSet(false, true)) return
        val koin = GlobalContext.getOrNull() ?: return
        val router = koin.get<BackendRouter>()
        val settingsRepository = koin.get<SettingsRepository>()
        val iconSizePx = (BRAND_ICON_PREHEAT_DP * resources.displayMetrics.density).roundToInt()
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val darkTheme = when (settingsRepository.themeSettingsSnapshot().colorMode) {
            ColorMode.Dark -> true
            ColorMode.Light -> false
            ColorMode.System -> systemDark
        }
        if (bootstrapDecision.needsColdBootstrap) {
            appScope.launch(Dispatchers.IO) {
                try {
                    withTimeoutOrNull(ColdStartBootstrapCoordinator.COLD_SPLASH_MAX_MS) {
                        val cachedModels = runCatching {
                            router.current.chat.models.modelsSnapshot()
                        }.onFailure { error ->
                            MineLog.w("MioApp", "读取缓存模型列表用于品牌图标预热失败", error)
                        }.getOrDefault(emptyList())
                        BrandIconPreheater.preheatToMemoryCache(
                            context = this@MioApp,
                            imageLoader = SingletonImageLoader.get(this@MioApp),
                            models = cachedModels,
                            darkTheme = darkTheme,
                            iconSizePx = iconSizePx,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w("MioApp", "冷启动品牌图标预热失败", e)
                } finally {
                    coldPrepReady.set(true)
                    coldPrepGate.complete(Unit)
                }
            }
        } else {
            launchAfterFirstFrame {
                val cachedModels = runCatching {
                    router.current.chat.models.modelsSnapshot()
                }.onFailure { error ->
                    MineLog.w("MioApp", "读取缓存模型列表用于品牌图标预热失败", error)
                }.getOrDefault(emptyList())
                try {
                    BrandIconPreheater.preheatToMemoryCache(
                        context = this@MioApp,
                        imageLoader = SingletonImageLoader.get(this@MioApp),
                        models = cachedModels,
                        darkTheme = darkTheme,
                        iconSizePx = iconSizePx,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w("MioApp", "热启动品牌图标预热失败", e)
                }
            }
        }
    }

    fun notifyFirstFrameDrawn() {
        firstFrameDrawn.complete(Unit)
    }

    private fun launchAfterFirstFrame(block: suspend CoroutineScope.() -> Unit) {
        appScope.launch {
            withTimeoutOrNull(DEFERRED_STARTUP_FALLBACK_MS) { firstFrameDrawn.await() }
            block()
        }
    }

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        if (isMainProcess()) {
            CrashGuard.install(this)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!isMainProcess()) return
        StyleSystemBootstrap.initialize(
            colorSource = AndroidColorSource,
            colorCatalog = AndroidColorCatalogFacade,
            devController = MioBuiltInStylePacks.devController(),
            primaryPackId = MioBuiltInStylePacks.PRIMARY_PACK_ID,
            builtInPacks = MioBuiltInStylePacks.builtIn,
            reservedLegacyIds = MioBuiltInStylePacks.RESERVED_LEGACY_IDS,
        )
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyLog()
                    .build(),
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectLeakedClosableObjects()
                    .penaltyLog()
                    .build(),
            )
        }
        appScope.launch(Dispatchers.IO) {
            for (line in logSinkQueue) {
                writeLogSinkLine(line)
            }
        }
        MineLog.install { level, tag, message, error ->
            val toLogcat = UiProbeController.shouldEmitToLogcat(tag, message)
            if (toLogcat) {
                when (level) {
                    MineLog.Level.W ->
                        if (error == null) Log.w(tag, message) else Log.w(tag, message, error)
                    MineLog.Level.E ->
                        if (error == null) Log.e(tag, message) else Log.e(tag, message, error)
                }
            }
            if (UiProbeController.isProbeTag(tag)) {
                UiProbeController.append(level, tag, message, error)
            }
            if (toLogcat) {
                sinkToFile(level, tag, message, error)
            }
        }
        UiProbeController.install(cacheDir)

        startKoin {
            androidContext(this@MioApp)
            modules(appModule, clientStorageModule, backendRouterModule)
        }
        com.mine.mio.feature.datamanage.AppRestartHooks.beforeRestart = {
            runCatching {
                kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeoutOrNull(1_500L) {
                        GlobalContext.getOrNull()?.getOrNull<com.mine.mio.core.mobile.VirtualDisplayController>()?.release()
                    }
                }
            }
            runCatching { GlobalContext.getOrNull()?.get<com.mine.mio.platform.rustcore.RustEmbeddedRuntime>()?.stop() }
        }

        // Rust 单核架构：同进程直嵌 Rust 内核（libmio_ffi.so）+ Android 原生插头，
        // 首帧前同步预挂回环（或远端 SWR）句柄，随后在后台启动并连接本机 Rust HTTP/SSE 服务。
        val koin = GlobalContext.get()
        // 冷启动引导决策与 Tier-2 缓存自愈（必须严格早于 SingletonImageLoader.setSafe，防止先建缓存后删）
        val bootstrapCoordinator = koin.get<ColdStartBootstrapCoordinator>()
        val bootstrapStore = koin.get<ColdStartBootstrapStore>()
        val currentEnv = ColdStartBootstrapCoordinator.currentEnvFingerprint(this)
        val confirmedCrash = ColdStartBootstrapCoordinator.detectConfirmedEarlyCrash(this, bootstrapStore)
        val decision = bootstrapCoordinator.prepareBeforeUi(
            cacheDir = cacheDir,
            currentEnv = currentEnv,
            confirmedEarlyCrash = confirmedCrash,
            clearCrashMarker = CrashReportStore(this)::clearCrashMarker,
            asyncDelete = { target ->
                appScope.launch(Dispatchers.IO) {
                    ColdStartBootstrapCoordinator.deleteOrphanPrunedTarget(target)
                }
            },
        )
        bootstrapDecision = decision
        bootstrapEnv = currentEnv
        if (decision.needsColdBootstrap) {
            coldPrepGate = CompletableDeferred()
            coldPrepReady.set(false)
        } else {
            coldPrepReady.set(true)
            coldPrepGate.complete(Unit)
        }
        // 进程级 10s 稳定收尾：无论是否启动 MainActivity（涵盖后台守护/定时唤醒及短时打开后退后台场景），
        // 只要进程未停留在崩溃兜底页且健康存活满 10s，即清零 boot_in_progress，防止晚发崩溃误触发自愈。
        appScope.launch(Dispatchers.IO) {
            ColdStartBootstrapCoordinator.cleanupOrphanPrunedCaches(cacheDir)
            kotlinx.coroutines.delay(ColdStartBootstrapCoordinator.STABILITY_WINDOW_MS)
            bootstrapCoordinator.markStableSessionIfHealthy(
                hasCrashMarker = CrashReportStore(this@MioApp).hasCrashMarker(),
            )
        }

        val router = koin.get<BackendRouter>()
        val cfg = koin.get<LocalNodeServerConfigStore>().readOrInit()
        val savedActiveNodeId = router.nodeStore.activeNodeId.value
        val savedRemoteProfile = savedActiveNodeId
            .takeIf { it.isNotBlank() && it != com.mine.mio.core.server.api.LOCAL_NODE_ID }
            ?.let { id -> router.nodeStore.nodes.value.firstOrNull { it.id == id } }
        if (savedRemoteProfile != null) {
            router.primeRemoteFromCache(savedRemoteProfile)
            val cachedAssistants = router.current.chat.assistants.assistantsSnapshot()
            val fallbackAssistant = cachedAssistants.firstOrNull()?.id.orEmpty()
            koin.get<com.mine.mio.core.domain.ChatSelection>().reloadFrom(
                snapshot = router.current.chat.selection.startupSnapshot(),
                fallbackAssistantId = fallbackAssistant,
                nodeId = savedRemoteProfile.id,
            )
        } else {
            router.primeLoopbackServer(cfg.toLoopbackProfile())
        }
        appScope.launch {
            if (savedRemoteProfile != null) {
                launch { router.reconnectPrimedRemote(savedRemoteProfile) }
            }
            koin.get<LocalNodeServerControllerImpl>().bootstrapOnAppStart()
            koin.get<com.mine.mio.feature.chat.notify.ChatRunNotificationRouter>().ensureStarted()
            koin.get<com.mine.mio.notify.AgentLiveUpdateCoordinator>().ensureStarted()
            launch {
                val api = koin.get<com.mine.mio.core.domain.api.MioApi>()
                var lastCount = -1
                api.tools.pluginRuntimeStatus.statuses.collect { map ->
                    if (router.nodeStore.activeNodeId.value != com.mine.mio.core.server.api.LOCAL_NODE_ID) {
                        return@collect
                    }
                    val running = map.values.count {
                        it.state == com.mine.mio.core.domain.tool.PluginRuntimeStatus.State.RUNNING
                    }
                    if (running != lastCount) {
                        lastCount = running
                        com.mine.mio.infra.MioDaemonService.sync(this@MioApp, running)
                    }
                }
            }
        }

        val sharedHttp = koin.get<OkHttpClient>()
        SingletonImageLoader.setSafe { context ->
            ImageLoader.Builder(context)
                .components {
                    add(SvgDecoder.Factory())
                    if (Build.VERSION.SDK_INT >= 28) {
                        add(AnimatedImageDecoder.Factory())
                    } else {
                        add(GifDecoder.Factory())
                    }
                    add(OkHttpNetworkFetcherFactory(sharedHttp))
                }
                .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
                .diskCache {
                    DiskCache.Builder()
                        .directory(context.cacheDir.resolve("image_cache"))
                        .maxSizePercent(0.02)
                        .build()
                }
                .build()
        }

        appScope.launch {
            if (koin.get<SettingsRepository>().crashAutoLogEnabled.first()) {
                koin.get<LogcatRecorder>().start()
            }
        }
        appScope.launch {
            val gate = koin.get<HttpCaptureGate>()
            koin.get<SettingsRepository>().preferenceSettings.collect { gate.set(it.httpBody) }
        }
        appScope.launch(Dispatchers.IO) {
            RichContentMemoryGate.installImageAspectCache(cacheDir)
        }
        launchAfterFirstFrame {
            GlobalContext.get().get<DaylightRepository>().refreshIfNeeded(force = false)
        }
        launchAfterFirstFrame {
            runCatching { GlobalContext.get().get<ClientActivityRepository>().recordLaunch() }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        RichContentMemoryGate.onTrimMemory(level)
        DesignSystemMemoryGate.onTrimMemory(level)
        if (!isMainProcess()) return
        val decision = decideTrimMemoryAction(level)
        if (decision.clearUiCaches) {
            runCatching { SingletonImageLoader.get(this).memoryCache?.clear() }
        }
        if (decision.releaseIdleAiBrowser) {
            runCatching {
                GlobalContext.getOrNull()?.getOrNull<com.mine.mio.core.browser.BrowserSession>()?.closeIfIdle()
            }
        }
        decision.rustAggressive?.let { aggressive ->
            appScope.launch(Dispatchers.IO) {
                runCatching {
                    GlobalContext.getOrNull()?.getOrNull<com.mine.mio.platform.rustcore.RustEmbeddedRuntime>()
                        ?.trimMemory(aggressive)
                }
            }
        }
    }

    internal data class TrimMemoryDecision(
        val clearUiCaches: Boolean,
        val releaseIdleAiBrowser: Boolean,
        val rustAggressive: Boolean?,
    )

    private fun isMainProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            runCatching {
                File("/proc/self/cmdline").readText().substringBefore('\u0000')
            }.getOrNull()
        }
        return name == null || name == packageName
    }

    private val logSinkFile: File? by lazy {
        val dir = getExternalFilesDir("logs") ?: return@lazy null
        runCatching { File(dir, "mine.log").also { it.parentFile?.mkdirs() } }.getOrNull()
    }

    private fun sinkToFile(level: MineLog.Level, tag: String, message: String, error: Throwable?) {
        val detail = error?.let { "\n${it.stackTraceToString().take(4096).trimEnd()}" }.orEmpty()
        logSinkQueue.trySend("${System.currentTimeMillis()} ${level.name} $tag: $message$detail\n")
    }

    private fun writeLogSinkLine(line: String) {
        val file = logSinkFile ?: return
        runCatching {
            if (file.length() > 4_000_000L) file.delete()
            file.appendText(line)
        }
    }

    internal companion object {
        private const val DEFERRED_STARTUP_FALLBACK_MS = 2_000L
        private const val BRAND_ICON_PREHEAT_DP = 24f

        /** 非 Compose 通知栏同步取色入口：仅由 `:app` 装配，经唯一 L1→L2 `StylePack.resolveColors` 管道解析 `primary`/`error`。 */
        internal fun resolveCurrentNotificationAccentColors(
            app: Application,
            settingsRepository: SettingsRepository,
        ): NotificationAccentColors {
            val themeSettings = settingsRepository.themeSettingsSnapshot()
            val effectSettings = settingsRepository.effectSettingsSnapshot()
            val systemDark = (app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val isDark = when (themeSettings.colorMode) {
                ColorMode.Dark -> true
                ColorMode.Light -> false
                ColorMode.System -> systemDark
            }
            val pack = StylePackRegistry.resolve(effectSettings.styleKitId)
            val baseInput = AndroidColorSource.resolveBaseColorInput(
                context = app,
                themeSettings = themeSettings,
                isDark = isDark,
            )
            val rawTuning = effectSettings.tuningByStyleKit[pack.id].orEmpty()
            return resolveNotificationAccentColors(pack = pack, baseInput = baseInput, rawTuning = rawTuning)
        }

        @Suppress("DEPRECATION")
        internal fun decideTrimMemoryAction(level: Int): TrimMemoryDecision {
            val clearUi = level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
            // 浏览器标签页属用户有状态页面而非可重建图片缓存：绝不在常规切后台（UI_HIDDEN/BACKGROUND）销毁，
            // 仅在旧系统 OOM 临界（COMPLETE）回收闲置 AI 遗留页。
            val releaseBrowser = level >= android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE
            // 对齐 Android 14+ 双档 onTrimMemory 契约（系统不再派发 RUNNING_* / MODERATE / COMPLETE）：
            // UI_HIDDEN(20) 轻度收缩，BACKGROUND(40) 即执行激进 Rust 页缓存与隔离体回收。
            val rustAggressive = when {
                level < android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> null
                level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                    level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> true
                else -> false
            }
            return TrimMemoryDecision(
                clearUiCaches = clearUi,
                releaseIdleAiBrowser = releaseBrowser,
                rustAggressive = rustAggressive,
            )
        }
    }
}
