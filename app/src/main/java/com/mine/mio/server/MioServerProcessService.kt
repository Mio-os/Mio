package com.mine.mio.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.util.Log
import android.webkit.WebView
import com.mine.mio.MainActivity
import com.mine.mio.R
import com.mine.mio.core.assembly.MioCoreScopes
import com.mine.mio.core.assembly.defaultServerCapabilitiesFor
import com.mine.mio.core.automation.trigger.TimeTriggerEngine
import com.mine.mio.core.backup.BackupPaths
import com.mine.mio.core.backup.RestoreReconciler
import com.mine.mio.core.browser.AndroidBrowserBackend
import com.mine.mio.core.browser.BrowserSession
import com.mine.mio.core.mobile.AndroidDeviceBackend
import com.mine.mio.core.mobile.MobileAdb
import com.mine.mio.core.mobile.MobileBridge
import com.mine.mio.core.mobile.MobileCapture
import com.mine.mio.core.mobile.VirtualDisplayController
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.plugin.AndroidJsSandboxEngine
import com.mine.mio.core.repository.security.KeystoreApiKeyCipher
import com.mine.mio.core.runtime.HeadlessBootstrap
import com.mine.mio.core.server.MioHttpServer
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerConfig
import com.mine.mio.core.workenv.android.AndroidPrivilegeManager
import com.mine.mio.core.workenv.android.AndroidPrivilegedShellExecutor
import com.mine.mio.core.workenv.android.RootShellBackend
import com.mine.mio.di.androidBackupPaths
import com.mine.mio.platform.rustcore.AndroidRustHostBridge
import com.mine.mio.platform.rustcore.MioRustNative
import com.mine.mio.platform.rustcore.RustEmbeddedRuntime
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.Koin
import org.koin.core.KoinApplication

/**
 * Android 独立 Server 进程前台服务（`android:process=":mio_server"`）：
 * 独占装载 Android 全部业务数据库、工作区、插件、自动化与 `MioServerServices`，
 * 直接复用 `core:assembly` 共享装配并通过 `MioHttpServer` 对外暴露 `/api/v1`（默认 `127.0.0.1`，可开局域网 `0.0.0.0`）。
 */
class MioServerProcessService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()
    private var wakeLock: PowerManager.WakeLock? = null
    private var koinApp: KoinApplication? = null
    private var httpServer: MioHttpServer? = null
    private var rustRuntime: RustEmbeddedRuntime? = null
    private var rustBoundConfig: ResolvedLocalServerConfig? = null
    private var rustJsSandbox: AndroidJsSandboxEngine? = null
    private lateinit var configStore: LocalNodeServerConfigStore

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { WebView.setDataDirectorySuffix("mio_server") }
        }
        installServerLogger()
        configStore = LocalNodeServerConfigStore(
            configFile = LocalNodeServerConfigStore.configFile(this),
            statusFile = LocalNodeServerConfigStore.statusFile(this),
            cipher = KeystoreApiKeyCipher(),
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        if (action == ACTION_STOP) {
            serviceScope.launch {
                shutdownServerLocked()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }

        val initialConfig = runCatching { configStore.readOrInit() }.getOrNull()
        publishNotification(
            subtitle = initialConfig?.let { "正在启动 ${it.bindHost}:${it.port}" } ?: "正在启动本机服务…",
        )
        acquireWakeLock()

        serviceScope.launch {
            when (action) {
                ACTION_RELOAD -> reloadHttpEndpoint()
                else -> ensureStarted()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching {
            rustRuntime?.stop()
            rustRuntime = null
            rustBoundConfig = null
        }
        runCatching {
            (rustJsSandbox as? AutoCloseable)?.close()
            rustJsSandbox = null
        }
        runCatching {
            httpServer?.stop()
            httpServer = null
        }
        runCatching {
            val koin = koinApp?.koin
            if (koin != null) {
                runCatching { koin.get<TimeTriggerEngine>().stop() }
                runCatching { koin.getOrNull<com.mine.mio.core.domain.harness.HarnessContext>()?.dispose() }
                runCatching { (koin.getOrNull<com.mine.mio.core.plugin.PluginJsEngine>() as? AutoCloseable)?.close() }
                runCatching { koin.get<MioCoreScopes>().shutdown() }
                closeAndroidServerDatabases(koin)
            }
            koinApp?.close()
            koinApp = null
        }
        runCatching {
            configStore.writeRuntimeStatus(
                LocalServerRuntimeStatus(running = false, pid = null, updatedAtMs = System.currentTimeMillis()),
            )
        }
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun ensureStarted() = lifecycleMutex.withLock {
        val cfg = configStore.readOrInit()
        if (rustRuntime != null) {
            val prev = rustBoundConfig
            val boundPort = rustRuntime?.currentInfo?.port ?: cfg.port
            if (prev != null &&
                prev.useRustEngine == cfg.useRustEngine &&
                prev.bindHost == cfg.bindHost &&
                boundPort == cfg.port &&
                prev.token == cfg.token
            ) {
                publishStatusRunning(cfg, boundPort)
                return@withLock
            }
            restartRust(cfg)
            return@withLock
        }
        if (httpServer != null && koinApp != null) {
            val boundPort = runCatching { httpServer!!.actualPort() }.getOrDefault(cfg.port)
            if (httpServer!!.config.host == cfg.bindHost &&
                boundPort == cfg.port &&
                httpServer!!.config.token == cfg.token
            ) {
                publishStatusRunning(cfg, boundPort)
                return@withLock
            }
            restartHttpOnly(cfg)
            return@withLock
        }

        try {
            runCatching { RestoreReconciler(androidBackupPaths(this)).reconcile() }
            if (cfg.useRustEngine && MioRustNative.isAvailable()) {
                startRustServer(cfg)
                return@withLock
            }
            val app = startAndroidServerKoin(applicationContext)
            koinApp = app
            app.koin.get<HeadlessBootstrap>().run(waitForSeeding = true)
            startHttpServer(app.koin, cfg)
        } catch (t: Throwable) {
            MineLog.e(TAG, "独立 Server 进程启动失败", t)
            runCatching { rustRuntime?.stop() }
            rustRuntime = null
            rustBoundConfig = null
            runCatching { (rustJsSandbox as? AutoCloseable)?.close() }
            rustJsSandbox = null
            runCatching { httpServer?.stop() }
            httpServer = null
            val failedKoin = koinApp?.koin
            if (failedKoin != null) {
                runCatching { failedKoin.get<TimeTriggerEngine>().stop() }
                runCatching { failedKoin.getOrNull<com.mine.mio.core.domain.harness.HarnessContext>()?.dispose() }
                runCatching { (failedKoin.getOrNull<com.mine.mio.core.plugin.PluginJsEngine>() as? AutoCloseable)?.close() }
                runCatching { failedKoin.get<MioCoreScopes>().shutdown() }
                closeAndroidServerDatabases(failedKoin)
            }
            runCatching { koinApp?.close() }
            koinApp = null
            configStore.writeRuntimeStatus(
                LocalServerRuntimeStatus(
                    running = false,
                    pid = Process.myPid(),
                    boundHost = cfg.bindHost,
                    actualPort = cfg.port,
                    updatedAtMs = System.currentTimeMillis(),
                    error = t.message ?: t.javaClass.simpleName,
                ),
            )
            publishNotification("启动失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private suspend fun reloadHttpEndpoint() = lifecycleMutex.withLock {
        val cfg = configStore.readOrInit()
        if (rustRuntime != null) {
            restartRust(cfg)
            return@withLock
        }
        if (koinApp == null) return@withLock
        restartHttpOnly(cfg)
    }

    private fun startRustServer(cfg: ResolvedLocalServerConfig) {
        val rt = RustEmbeddedRuntime()
        val jsSandbox = runCatching { AndroidJsSandboxEngine(applicationContext) }.getOrNull()
        val browserSession = BrowserSession()
        val rootBackend = RootShellBackend()
        val adb = MobileAdb(applicationContext)
        val privMgr = AndroidPrivilegeManager(applicationContext, rootBackend, adb)
        val privShell = AndroidPrivilegedShellExecutor(privMgr, rootBackend, adb)
        val deviceBackend = AndroidDeviceBackend(
            bridge = MobileBridge(applicationContext),
            capture = MobileCapture(),
            adb = adb,
            shotDir = File(cacheDir, "mobile_screenshot"),
            privilegedShell = privShell,
            virtualDisplay = VirtualDisplayController(applicationContext),
        )
        val workEnvEngine = com.mine.mio.core.workenv.android.AndroidWorkEnvFactory.create(
            context = applicationContext,
            adbExecutor = adb,
            rootBackend = rootBackend,
            privilegeGateway = privMgr,
        )
        val databasesDir = getDatabasePath(BackupPaths.MAIN_DB).parentFile
            ?: File(filesDir.parentFile, "databases")
        val res = rt.start(
            dataDir = filesDir,
            databasesDir = databasesDir,
            nodeName = cfg.nodeName,
            explicitToken = cfg.token,
            host = cfg.bindHost,
            port = cfg.port,
            bridge = AndroidRustHostBridge(
                browserProvider = { AndroidBrowserBackend(browserSession, applicationContext) },
                deviceProvider = { deviceBackend },
                sandboxProvider = { jsSandbox },
                workenvCapsProvider = {
                    AndroidProotSandboxResolver.workenvCapabilities(workEnvEngine, filesDir)
                },
                prootLaunchSpecProvider = { req ->
                    AndroidProotSandboxResolver.resolveProotLaunchSpec(workEnvEngine, req)
                },
                privilegedExecProvider = { req ->
                    AndroidProotSandboxResolver.executePrivilegedShell(workEnvEngine, req)
                },
                linuxEnvProvider = { workEnvEngine.linuxEnv },
                rootfsDirProvider = { envId ->
                    AndroidProotSandboxResolver.resolveContainerRootfsDir(workEnvEngine, envId)
                },
                hostFsProvider = { AndroidProotSandboxResolver.createHostFsDelegate(workEnvEngine) },
                workenvCapabilityDetailProvider = { workEnvEngine.probe.get() },
            ),
        ).getOrThrow()
        rustJsSandbox = jsSandbox
        rustRuntime = rt
        rustBoundConfig = cfg
        publishStatusRunning(cfg, res.port)
    }

    private fun restartRust(cfg: ResolvedLocalServerConfig) {
        runCatching { rustRuntime?.stop() }
        rustRuntime = null
        rustBoundConfig = null
        runCatching { (rustJsSandbox as? AutoCloseable)?.close() }
        rustJsSandbox = null
        try {
            startRustServer(cfg)
        } catch (t: Throwable) {
            MineLog.e(TAG, "重载本机 Rust Server 端点失败", t)
            configStore.writeRuntimeStatus(
                LocalServerRuntimeStatus(
                    running = false,
                    pid = Process.myPid(),
                    boundHost = cfg.bindHost,
                    actualPort = cfg.port,
                    updatedAtMs = System.currentTimeMillis(),
                    error = t.message ?: t.javaClass.simpleName,
                ),
            )
            publishNotification("端点重载失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private suspend fun restartHttpOnly(cfg: ResolvedLocalServerConfig) {
        val koin = koinApp?.koin ?: return
        runCatching { httpServer?.stop() }
        httpServer = null
        try {
            startHttpServer(koin, cfg)
        } catch (t: Throwable) {
            MineLog.e(TAG, "重载本机 HTTP 端点失败", t)
            configStore.writeRuntimeStatus(
                LocalServerRuntimeStatus(
                    running = false,
                    pid = Process.myPid(),
                    boundHost = cfg.bindHost,
                    actualPort = cfg.port,
                    updatedAtMs = System.currentTimeMillis(),
                    error = t.message ?: t.javaClass.simpleName,
                ),
            )
            publishNotification("端点重载失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private suspend fun startHttpServer(koin: Koin, cfg: ResolvedLocalServerConfig) {
        val serverConfig = ServerConfig(
            host = cfg.bindHost,
            port = cfg.port,
            token = cfg.token,
            nodeId = cfg.nodeId,
            nodeName = cfg.nodeName,
            osName = "Android ${Build.VERSION.RELEASE}",
            platform = HostPlatform.ANDROID,
            capabilities = defaultServerCapabilitiesFor(HostPlatform.ANDROID),
        )
        serverConfig.validate()
        val server = MioHttpServer(
            config = serverConfig,
            services = koin.get<MioServerServices>(),
        ).start(wait = false)
        httpServer = server
        val actualPort = runCatching { server.actualPort() }.getOrDefault(cfg.port)
        publishStatusRunning(cfg, actualPort)
    }

    private fun publishStatusRunning(cfg: ResolvedLocalServerConfig, actualPort: Int) {
        configStore.writeRuntimeStatus(
            LocalServerRuntimeStatus(
                running = true,
                pid = Process.myPid(),
                boundHost = cfg.bindHost,
                actualPort = actualPort,
                updatedAtMs = System.currentTimeMillis(),
                error = null,
            ),
        )
        val scopeLabel = if (cfg.exposeLan) "局域网 0.0.0.0:$actualPort" else "本机 127.0.0.1:$actualPort"
        publishNotification("监听 $scopeLabel · PID ${Process.myPid()}")
    }

    private suspend fun shutdownServerLocked() = lifecycleMutex.withLock {
        runCatching { rustRuntime?.stop() }
        rustRuntime = null
        rustBoundConfig = null
        runCatching { (rustJsSandbox as? AutoCloseable)?.close() }
        rustJsSandbox = null
        runCatching { httpServer?.stop() }
        httpServer = null
        val koin = koinApp?.koin
        if (koin != null) {
            runCatching { koin.get<TimeTriggerEngine>().stop() }
            runCatching { koin.getOrNull<com.mine.mio.core.domain.harness.HarnessContext>()?.dispose() }
            runCatching { (koin.getOrNull<com.mine.mio.core.plugin.PluginJsEngine>() as? AutoCloseable)?.close() }
            runCatching { koin.get<MioCoreScopes>().shutdown() }
            closeAndroidServerDatabases(koin)
        }
        runCatching { koinApp?.close() }
        koinApp = null
        configStore.writeRuntimeStatus(
            LocalServerRuntimeStatus(running = false, pid = null, updatedAtMs = System.currentTimeMillis()),
        )
        releaseWakeLock()
    }

    private fun installServerLogger() {
        val logFile = runCatching {
            val dir = getExternalFilesDir("logs") ?: return@runCatching null
            File(dir, "mio-server.log").also { it.parentFile?.mkdirs() }
        }.getOrNull()
        val logLock = Any()
        MineLog.install { level, tag, message, error ->
            when (level) {
                MineLog.Level.W -> if (error == null) Log.w(tag, message) else Log.w(tag, message, error)
                MineLog.Level.E -> if (error == null) Log.e(tag, message) else Log.e(tag, message, error)
            }
            if (logFile != null) {
                synchronized(logLock) {
                    runCatching {
                        if (logFile.length() > 4_000_000L) logFile.delete()
                        val detail = error?.let { "\n${it.stackTraceToString().take(4096).trimEnd()}" }.orEmpty()
                        logFile.appendText("${System.currentTimeMillis()} ${level.name} $tag: $message$detail\n")
                    }
                }
            }
        }
    }

    private fun acquireWakeLock() {
        val current = wakeLock
        if (current != null && current.isHeld) {
            runCatching { current.acquire(WAKELOCK_TIMEOUT_MS) }
            return
        }
        val pm = getSystemService(PowerManager::class.java) ?: return
        runCatching {
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Mio:ServerProcessWakeLock")
            lock.setReferenceCounted(false)
            lock.acquire(WAKELOCK_TIMEOUT_MS)
            wakeLock = lock
        }.onFailure { MineLog.w(TAG, "申请 Server WakeLock 失败", it) }
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
    }

    private fun publishNotification(subtitle: String) {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Mio 本机 Server 服务",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "独立进程运行 Mio Server，支持本机回环与局域网节点连接"
            setShowBadge(false)
        }
        manager?.createNotificationChannel(channel)
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Mio Server 运行中")
            .setContentText(subtitle)
            .setOngoing(true)
            .setContentIntent(contentPendingIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val TAG = "MioServerProc"
        const val ACTION_START = "com.mine.mio.server.ACTION_START"
        const val ACTION_RELOAD = "com.mine.mio.server.ACTION_RELOAD"
        const val ACTION_STOP = "com.mine.mio.server.ACTION_STOP"
        private const val CHANNEL_ID = "mio_local_server_process"
        private const val NOTIFICATION_ID = 0x4D4960
        private const val WAKELOCK_TIMEOUT_MS = 12L * 60 * 60 * 1000L

        fun start(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, MioServerProcessService::class.java).setAction(ACTION_START)
            runCatching { app.startForegroundService(intent) }
                .onFailure { MineLog.w(TAG, "拉起独立 Server 前台服务受限：${it.message}", it) }
        }

        fun reload(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, MioServerProcessService::class.java).setAction(ACTION_RELOAD)
            runCatching { app.startForegroundService(intent) }
                .onFailure { MineLog.w(TAG, "重载独立 Server 端点受限：${it.message}", it) }
        }

        fun stop(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, MioServerProcessService::class.java).setAction(ACTION_STOP)
            runCatching { app.startService(intent) }
                .onFailure { runCatching { app.stopService(Intent(app, MioServerProcessService::class.java)) } }
        }
    }
}
