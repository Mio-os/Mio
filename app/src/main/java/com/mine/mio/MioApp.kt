package com.mine.mio

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import android.os.StrictMode
import android.util.Log
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.svg.SvgDecoder
import com.mine.mio.core.backup.BackupPaths
import com.mine.mio.core.backup.RestoreFiles
import com.mine.mio.core.backup.RestoreReconciler
import com.mine.mio.core.domain.debug.HttpCaptureGate
import com.mine.mio.core.domain.repository.AttachmentRepository
import com.mine.mio.core.domain.repository.ClientActivityRepository
import com.mine.mio.core.domain.repository.DaylightRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.RestorePhase
import com.mine.mio.core.designsystem.diagnostics.UiProbeController
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.repository.di.repositoryModule
import com.mine.mio.di.appModule
import com.mine.mio.di.backendRouterModule
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentMemoryGate
import com.mine.mio.feature.logcat.LogcatRecorder
import com.mine.mio.infra.BootstrapService
import com.mine.mio.infra.CrashGuard
import com.mine.mio.platform.rustcore.MioRustNative
import com.mine.mio.server.LocalNodeServerConfigStore
import com.mine.mio.server.LocalNodeServerControllerImpl
import com.mine.mio.core.remote.BackendRouter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.File
import kotlin.jvm.Synchronized
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin

class MioApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // 首内容帧提交闸门：非首屏后台杂活等待主界面完成首帧提交（或 2s 后台拉起兜底超时）再启动，
    // 防止冷启动前 300ms 磁盘清理/队列/定位与当前会话首屏 Room 查询抢锁。
    private val firstFrameDrawn = CompletableDeferred<Unit>()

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
        // 崩溃守护最早安装：此后任何未捕获异常都会留档，供下次启动兜底页消费
        if (isMainProcess()) {
            CrashGuard.install(this)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!isMainProcess()) return
        // 只在 debuggable 构建装 StrictMode（release 零开销）：把主线程磁盘 IO/网络调用点连栈打出来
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
        // 日志汇点最先装配（须在 startKoin 之前），未装配时日志静默丢弃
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
        // 运行期探针总控装配（默认全关零开销；设置→偏好→调试可即时翻转，高频明细落旁路文件）
        UiProbeController.install(cacheDir)
        val useEmbeddedRust = LocalNodeServerConfigStore.isEmbeddedRustFast(this)
        val useJvmLocalKernel = !useEmbeddedRust
        // 单进程数据恢复对账：开库前同步处理 APPLYING/ROLLBACK_READY，其余阶段延后到首帧后清理
        val restorePaths = BackupPaths(
            filesDir = filesDir,
            databasesDir = getDatabasePath(BackupPaths.MAIN_DB).parentFile
                ?: File(filesDir.parentFile, "databases"),
            sharedPrefsDir = File(filesDir.parentFile, "shared_prefs"),
        )
        val reconciler = RestoreReconciler(restorePaths)
        when (RestoreFiles.readState(restorePaths)?.phase) {
            RestorePhase.APPLYING, RestorePhase.ROLLBACK_READY ->
                runCatching { reconciler.reconcile() }
                    .onFailure { MineLog.e("RestoreReconciler", "启动对账失败（同步回滚）", it) }
            else -> launchAfterFirstFrame {
                runCatching { reconciler.reconcile() }
                    .onFailure { MineLog.e("RestoreReconciler", "启动对账失败（后台清理）", it) }
            }
        }
        // Koin 先起：Coil 装配要按类型取共享 OkHttp 客户端（取不到就该启动时炸）
        startKoin {
            androidContext(this@MioApp)
            modules(appModule, repositoryModule, backendRouterModule)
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
        if (useEmbeddedRust) {
            // 主进程直嵌 Rust 模式（默认）：同进程拉起 Rust 内核 + 全 5 大 Android 原生插头，共用同份 databases/ 与 files/，
            // 首帧前同步预挂回环（或远端 SWR）句柄，绝不初始化 JVM Room / BootstrapService，彻底避免双引擎争锁。
            val koin = GlobalContext.get()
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
        } else {
            val koin = GlobalContext.get()
            val router = koin.get<BackendRouter>()
            val savedActiveNodeId = router.nodeStore.activeNodeId.value
            val savedRemoteProfile = savedActiveNodeId
                .takeIf { it.isNotBlank() && it != com.mine.mio.core.server.api.LOCAL_NODE_ID }
                ?.let { id -> router.nodeStore.nodes.value.firstOrNull { it.id == id } }
            if (savedRemoteProfile != null) {
                // 冷启动自动恢复上次远端节点：首帧前同步挂 L2 磁盘 SWR 插销（零网络阻塞），后台异步探活并建连 SSE。
                router.primeRemoteFromCache(savedRemoteProfile)
                val cachedAssistants = router.current.chat.assistants.assistantsSnapshot()
                val fallbackAssistant = cachedAssistants.firstOrNull()?.id.orEmpty()
                koin.get<com.mine.mio.core.domain.ChatSelection>().reloadFrom(
                    snapshot = router.current.chat.selection.startupSnapshot(),
                    fallbackAssistantId = fallbackAssistant,
                    nodeId = savedRemoteProfile.id,
                )
            }
            appScope.launch {
                koin.get<com.mine.mio.feature.chat.notify.ChatRunNotificationRouter>().ensureStarted()
                koin.get<com.mine.mio.notify.AgentLiveUpdateCoordinator>().ensureStarted()
                if (savedRemoteProfile != null) {
                    router.reconnectPrimedRemote(savedRemoteProfile)
                }
                koin.get<com.mine.mio.core.domain.tool.TodoListStore>()
                koin.get<com.mine.mio.core.runtime.AgentRuntime>().awaitReady()
                com.mine.mio.core.assembly.activatePluginBridges(koin)
            }
            launchAfterFirstFrame {
                com.mine.mio.generation.VideoQueue.run(
                    this@MioApp,
                    GlobalContext.get().get(),
                )
            }
            launchAfterFirstFrame {
                GlobalContext.get()
                    .get<com.mine.mio.core.domain.generation.ComfyImageJobs>(org.koin.core.qualifier.named("local_backend"))
                    .run()
            }
        }
        val sharedHttp = GlobalContext.get().get<OkHttpClient>()
        // 品牌 logo（assets/icons 下 SVG）经 Coil 解码；背景图 URL 经 OkHttp 网络加载
        SingletonImageLoader.setSafe { context ->
            ImageLoader.Builder(context)
                .components {
                    add(SvgDecoder.Factory())
                    // 动态图须显式注册 + SDK 分支（R8 会裁掉 ServiceLoader 注册；AnimatedImageDecoder 需 API 28，低版本降级 GifDecoder）
                    if (Build.VERSION.SDK_INT >= 28) {
                        add(AnimatedImageDecoder.Factory())
                    } else {
                        add(GifDecoder.Factory())
                    }
                    // 共享 OkHttp：直接收下 core:network 的共享实例（图片请求也进抓包页可见）
                    add(OkHttpNetworkFetcherFactory(sharedHttp))
                }
                // 缓存显式化：写明目录与上限（数值即默认值），不让缓存参数随库升级静默漂移
                .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
                .diskCache {
                    DiskCache.Builder()
                        .directory(context.cacheDir.resolve("image_cache"))
                        .maxSizePercent(0.02)
                        .build()
                }
                .build()
        }
        if (useJvmLocalKernel) {
            // 首次启动播种内置数据（幂等，异步不阻塞主线程）；先挂系统唤醒监听再启 TimeTriggerEngine
            appScope.launch {
                val koin = GlobalContext.get()
                com.mine.mio.infra.AutomationWakeupScheduler.attach(this@MioApp, koin.get())
                koin.get<BootstrapService>().run()
            }
            // 附件垃圾回收：首帧提交后再清扫 upload 孤儿，不与冷启动首屏 Room 查询抢 IO/WAL 锁
            launchAfterFirstFrame {
                val attachments = GlobalContext.get()
                    .get<AttachmentRepository>(org.koin.core.qualifier.named("local_backend"))
                attachments.sweepOrphans()
            }
        }
        // 崩溃常开日志：开关开启则启动即录制（异步读设置，崩溃时自动留档）
        appScope.launch {
            val koin = GlobalContext.get()
            if (koin.get<SettingsRepository>().crashAutoLogEnabled.first()) {
                koin.get<LogcatRecorder>().start()
            }
        }
        // 抓包闸同步：订阅偏好流把「记录 HTTP 响应体」灌进同步快照，拨动即时生效
        appScope.launch {
            val koin = GlobalContext.get()
            val gate = koin.get<HttpCaptureGate>()
            koin.get<SettingsRepository>().preferenceSettings.collect { gate.set(it.httpBody) }
        }
        // L0 外链 Markdown 图片宽高比持久化镜像：后台 IO 预热内存快照（零主线程 IO，首帧即占准真高）
        appScope.launch(Dispatchers.IO) {
            RichContentMemoryGate.installImageAspectCache(cacheDir)
        }
        // 昼夜时钟预热与冷启动活跃统计：首帧提交后再跑，零阻塞冷启关键路径
        launchAfterFirstFrame {
            GlobalContext.get().get<DaylightRepository>().refreshIfNeeded(force = false)
        }
        launchAfterFirstFrame {
            runCatching { GlobalContext.get().get<ClientActivityRepository>().recordLaunch() }
        }
    }

    // 内存压力转发：释放公共渲染缓存，并在退后台 / 低内存时主动回收 Coil 内存缓存与空闲 WebView，
    // 防止单进程常驻（含开放局域网服务）因历史 UI 资源滞留被系统 LMK 查杀。
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        RichContentMemoryGate.onTrimMemory(level)
        if (!isMainProcess()) return
        val decision = decideTrimMemoryAction(level)
        if (decision.clearUiCaches) {
            runCatching { SingletonImageLoader.get(this).memoryCache?.clear() }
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
        /** `null` 表示无需通知 Rust 缩容；`false` 轻度释放；`true` 激进缩容。 */
        val rustAggressive: Boolean?,
    )

    // 主进程判定：:restart / :assist 进程不能初始化第二套 Koin/Room/DataStore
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

    // 日志文件汇点：W/E 行另落 files/logs/mine.log（adb 直读，不经 logd）作取证旁路；4MB 帽循环回收
    private val logSinkFile: File? by lazy {
        val dir = getExternalFilesDir("logs") ?: return@lazy null
        runCatching { File(dir, "mine.log").also { it.parentFile?.mkdirs() } }.getOrNull()
    }

    @Synchronized
    private fun sinkToFile(level: MineLog.Level, tag: String, message: String, error: Throwable?) {
        val file = logSinkFile ?: return
        runCatching {
            if (file.length() > 4_000_000L) file.delete()
            val detail = error?.let { "\n${it.stackTraceToString().take(4096).trimEnd()}" }.orEmpty()
            file.appendText("${System.currentTimeMillis()} ${level.name} $tag: $message$detail\n")
        }
    }

    internal companion object {
        private const val DEFERRED_STARTUP_FALLBACK_MS = 2_000L

        @Suppress("DEPRECATION")
        internal fun decideTrimMemoryAction(level: Int): TrimMemoryDecision {
            val clearUi = level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
            val rustAggressive = when {
                level < android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> null
                level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                    level >= android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE -> true
                else -> false
            }
            return TrimMemoryDecision(clearUiCaches = clearUi, rustAggressive = rustAggressive)
        }
    }
}
