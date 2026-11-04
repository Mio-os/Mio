package com.mine.minechat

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
import com.mine.minechat.core.backup.BackupPaths
import com.mine.minechat.core.backup.RestoreFiles
import com.mine.minechat.core.backup.RestoreReconciler
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.debug.HttpCaptureGate
import com.mine.minechat.core.domain.repository.AttachmentRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.RestorePhase
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.model.log.ProbeGate
import com.mine.minechat.core.repository.di.repositoryModule
import com.mine.minechat.di.appModule
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentMemoryGate
import com.mine.minechat.feature.logcat.LogcatRecorder
import com.mine.minechat.infra.BootstrapService
import com.mine.minechat.infra.CrashGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import kotlin.jvm.Synchronized
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin

class MineChatApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 已 start 未 stop 的 Activity 计数（记忆沉淀触发④同款口径，见 [registerHiddenCallbacks]）。 */
    private var startedActivities = 0

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        // :restart 跳板进程只负责拉起 MainActivity，不装崩溃守护、不碰 Koin/Room/DataStore。
        if (isMainProcess()) {
            // 崩溃守护最早安装：此后任何未捕获异常都会留档（堆栈 + 日志 + 标记），供下次启动兜底页消费
            CrashGuard.install(this)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!isMainProcess()) return
        // P1-1 取证：只在 debuggable 构建（debug / strict 诊断型）装 StrictMode，release 零开销。
        // 目的 = 把「主线程偷偷做磁盘 IO / 网络」的调用点连栈打出来（logcat tag = StrictMode）。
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
        // 日志汇点最先装配：此后全仓 MineLog 的预期内失败都落 android.util.Log。
        // 位置必须在 startKoin 之前——启动装配自身也属「可能打日志的动作」。
        // 缺省 sink 是空实现，未装配时日志静默丢弃（JVM 单测零副作用）。
        MineLog.install { level, tag, message, error ->
            when (level) {
                MineLog.Level.W ->
                    if (error == null) Log.w(tag, message) else Log.w(tag, message, error)
                MineLog.Level.E ->
                    if (error == null) Log.e(tag, message) else Log.e(tag, message, error)
            }
            sinkToFile(level, tag, message, error)
        }
        // 取证探针发射闸：
        // 关 = 按标签静默取证全家（MineLog.silence 汇点收口、调用点零改动、logcat 与 mine.log 同步安静）；
        // 机械层（逐帧采集/帧回调/测量计时）由各探针对象内部判 ProbeGate.ON 自闸，不依赖本段。
        // 在闸外的（关闸照常落盘）：AppNav 哨兵 + 一切契约失败收容（快照读写失败 / WebView 崩溃 /
        // 通知投递失败 / RichParse 清洗异常 / RichFreeze 定格失败 / RichConsole JS 错误）。
        if (!ProbeGate.ON) {
            listOf(
                "RichRepro",  // 富内容卡 + 换版闪 + 点火 + 键换代 + B 系列 + Tailwind 标定……
                "GeoProbe",   // 逐帧几何（含键盘窗）
                "ThinkProbe", // 思考复现 + Gemini 思考增量
                "RichPerf",   // 正文构建/富内容测量（BodyBuildProbe 汇总行）
                "ChatScroll", // 滚动链路取证（列表手势/脱离/回归 + Pin 指令 + 预览尾钉，随闸静默）
            ).forEach(MineLog::silence)
        }
        // 数据恢复对账：APPLYING / ROLLBACK_READY 动的是活库，必须在 Room 开库之前完成；
        // 但「删副本」这类重活不能占着主线程——恢复完整量数据后首启会同步 deleteRecursively
        // 整棵 .restore/.rollback 树（三库副本 + 全量附件），千级文件可达数秒，直接顶 ANR 线。
        // 分流：APPLYING / ROLLBACK_READY = 活库半换状态 ⇒ 同步（罕见：仅恢复中途崩溃）；
        //       其余（null / PREPARED / COMMITTED）= 只动副本、不碰活库 ⇒ 丢 IO，主线程立刻画首帧。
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
            else -> appScope.launch {
                runCatching { reconciler.reconcile() }
                    .onFailure { MineLog.e("RestoreReconciler", "启动对账失败（后台清理）", it) }
            }
        }
        // Koin 先起：下面的 Coil 装配要按类型取共享 OkHttp 客户端（取不到就该在启动时炸，而不是首次加载图片时才炸）
        startKoin {
            androidContext(this@MineChatApp)
            modules(appModule, repositoryModule)
        }
        val sharedHttp = GlobalContext.get().get<OkHttpClient>()
        // 品牌 logo（assets/icons 下 SVG）经 Coil 解码；背景图 URL 经 OkHttp 网络加载
        SingletonImageLoader.setSafe { context ->
            ImageLoader.Builder(context)
                .components {
                    add(SvgDecoder.Factory())
                    // 动态图：
                    // 必须**显式注册 + SDK 分支**，两个原因缺一不可：
                    //  ① 不能只靠 coil-gif 自带的 ServiceLoader 注册——release 的 R8 会把
                    //     `META-INF/services/coil3.util.DecoderServiceLoaderTarget` 与目标类整包裁掉
                    //     （静态分析看不到 `ServiceLoader.load` 的字符串查找），已在 mapping/usage 实证；
                    //  ② 不能无条件 `add(AnimatedImageDecoder.Factory())`——它 `@RequiresApi(28)`，
                    //     本项目 minSdk = 26，26/27 机上会直接踩 ImageDecoder 崩溃。
                    // 降级：SDK < 28 用 GifDecoder（Movie 实现，仅 GIF；动态 WebP 停留在首帧）。
                    if (Build.VERSION.SDK_INT >= 28) {
                        add(AnimatedImageDecoder.Factory())
                    } else {
                        add(GifDecoder.Factory())
                    }
                    // 共享 OkHttp：此前这里是 `OkHttpNetworkFetcherFactory`，
                    // 让 Coil 自建**第 8 个** OkHttpClient（自带独立连接池与线程池，且图片请求在抓包页看不到）。
                    // OkHttpClient 本身即 Call.Factory，这个重载直接收下共享实例。无内存代价：抓包拦截器只抄
                    // **请求体**（图片是 GET，无体）；响应体开关虽已接线，但图片是 image/* 二进制、命中
                    // 「非文本不采集」，连 tee 都不包（零拷贝，见 NetworkDebugInterceptor）。
                    add(OkHttpNetworkFetcherFactory(sharedHttp))
                }
                // 缓存**显式化**（性能债务 #6）：Coil 3 默认本来就有两级缓存，此处显式写出目录与上限，
                // 数值取的就是默认值（内存 25% 应用内存 / 磁盘 cacheDir/image_cache 占空闲空间 2%）——
                // 目的不是调参，而是让「占多少内存、落在哪个目录、上限多少」写进代码可查，不随库升级静默漂移。
                .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
                .diskCache {
                    DiskCache.Builder()
                        .directory(context.cacheDir.resolve("image_cache"))
                        .maxSizePercent(0.02)
                        .build()
                }
                .build()
        }
        // 首次启动播种内置服务商/助手（幂等，异步避免阻塞主线程）
        appScope.launch {
            GlobalContext.get().get<BootstrapService>().run()
        }
        // 崩溃常开日志：开关开启则启动即录制（appScope 异步读设置，不阻塞主线程；崩溃时自动留档）
        appScope.launch {
            val koin = GlobalContext.get()
            if (koin.get<SettingsRepository>().crashAutoLogEnabled.first()) {
                koin.get<LogcatRecorder>().start()
            }
        }
        // 抓包闸同步：设置页「记录 HTTP 响应体」是 suspend + Flow，而拦截器跑在 OkHttp 线程的同步栈上
        // ⇒ 这里订阅一次偏好流把值灌进同步快照（冷启动回填、此后每次拨动即时生效，下一条请求起）。
        appScope.launch {
            val koin = GlobalContext.get()
            val gate = koin.get<HttpCaptureGate>()
            koin.get<SettingsRepository>().preferenceSettings.collect { gate.set(it.httpBody) }
        }
        // 附件垃圾回收（P9-2 单段式）：upload 真相目录按引用差集清扫（选择即落 upload，无暂存段）。
        // 「选完没发就退走 / 进程被杀」的漏路径根本没有代码可打补丁，而差集是「按引用集合」全量判定，
        // 天然覆盖所有漏路径。异步、不阻塞首帧；年龄闸门（5 分钟）保住正在编辑中的附件。
        appScope.launch {
            val attachments = GlobalContext.get().get<AttachmentRepository>()
            attachments.sweepOrphans()
        }
        // 记忆沉淀触发④（M1，方案 D5）：应用切后台 = 闲置计时未必能走完，有 pending 的现在开跑。
        // 自建 Activity 计数（与 feature:chat AppForegroundTracker 同口径：不引 lifecycle-process——
        // 其 ON_STOP 带 ~700ms 去抖，对「切后台即整理」是多余延迟；app 摸不到那个 internal 类，故此处同法自建）。
        registerActivityLifecycleCallbacks(hiddenCallbacks)
    }

    /** 主进程判定：RestartActivity 跑在 `:restart` 进程，不能让它初始化第二套 Koin/Room/DataStore。 */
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

    /** 触发④的回调体（见 [onCreate] 尾注）。 */
    private val hiddenCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            startedActivities++
        }

        override fun onActivityStopped(activity: Activity) {
            startedActivities--
            if (startedActivities <= 0) {
                startedActivities = 0
                // 后台整理 = 模型调用级耗时 → 丢 appScope 后台跑，Koin 取值容错（启动极早期切后台不炸）
                appScope.launch {
                    runCatching { GlobalContext.get().get<MemoryConsolidationScheduler>().onAppHidden() }
                }
            }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /**
     * 内存压力转发（富内容 T13 阶梯：宿主未装配 = 无可释放资产 = 零动作；主线程系统契约）。
     * 门 = feature:chat 公共静态（不解析 Koin——解析即建宿主实例，反向破坏惰性）。
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        RichContentMemoryGate.onTrimMemory(level)
    }

    /**
     * 文件汇点：本机 ROM 的 logd 带按包流控（LOG_FLOWCTRL 配额丢行），重度诊断日志
     * 一轮后整包被丢、logcat 致盲。W/E 行另落应用外部 files 目录（`files/logs/mine.log`，adb 直读、
     * 不经 logd）作取证旁路。4MB 帽循环回收；写失败静默（汇点契约：不得抛）。
     */
    private val logSinkFile: File? by lazy {
        val dir = getExternalFilesDir("logs") ?: return@lazy null
        runCatching { File(dir, "mine.log").also { it.parentFile?.mkdirs() } }.getOrNull()
    }

    @Synchronized
    private fun sinkToFile(level: MineLog.Level, tag: String, message: String, error: Throwable?) {
        val file = logSinkFile ?: return
        runCatching {
            if (file.length() > 4_000_000L) file.delete()
            file.appendText("${System.currentTimeMillis()} ${level.name} $tag: $message${error?.let { " | $it" } ?: ""}\n")
        }
    }
}