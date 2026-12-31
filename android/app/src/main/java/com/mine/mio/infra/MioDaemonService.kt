package com.mine.mio.infra

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.edit
import com.mine.mio.MainActivity
import com.mine.mio.R
import com.mine.mio.core.domain.tool.DaemonState
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// 强力后台保活前台服务：
// 正交承接两类本机保活需求，且所有 Service 启停/通知刷新统一收敛至主线程 Looper 串行执行：
// 1. 持久化常驻（本机运行中通道插件 / 局域网开放）：写入 mio_daemon_prefs + START_STICKY + onTaskRemoved 自恢复 + Watchdog 巡检；
// 2. 纯内存瞬态负载（嵌入式 Rust 回合 / 子代理 / 后台作业）：零 SP 写盘污染、零重启闹钟，任务期锁住 FOREGROUND_SERVICE + WakeLock，
//    归零时经短暂防抖窗口二次核验后干净停服，消除后台连续轮次 1 -> 0 -> 1 掉 FGS 风险。
class MioDaemonService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            if (!shouldKeepAlive(this)) {
                cancelPendingTransientStop()
                stopDaemonForeground()
                return START_NOT_STICKY
            }
            // 迟到 ACTION_STOP 到达时保活判据已重新为真：绝不误停服务，取消挂起停服并继续向下刷新前台保活。
            cancelPendingTransientStop()
        }
        val activeCount = intent?.getIntExtra(EXTRA_ACTIVE_COUNT, lastActiveCount) ?: lastActiveCount
        lastActiveCount = activeCount
        val exposeLan = com.mine.mio.server.LocalNodeServerConfigStore.readExposeLanFast(this)
        lastExposeLan = exposeLan
        val persistent = shouldPersistentlyKeepAlive(this) || activeCount > 0 || exposeLan
        if (!persistent && !hasTransientWorkload()) {
            // 若经 startForegroundService 拉起但竞态下已无需保活，先满足 Android 8-16 startForeground 契约再立即退出，避免 ForegroundServiceDidNotStartInTimeException。
            cancelPendingTransientStop()
            runCatching {
                publishNotification(0, false)
                stopForeground(STOP_FOREGROUND_REMOVE)
            }.onFailure { MineLog.w("MioDaemon", "竞态空载收口前台通知异常", it) }
            if (activeService === this) activeService = null
            releaseWakeLock()
            _state.value = DaemonState(running = false)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            cancelPendingTransientStop()
            activeService = this
            publishNotification(activeCount, exposeLan)
            acquireWakeLock()
            _state.value = DaemonState(running = true, lastError = null)
        } catch (e: Throwable) {
            val msg = "${e.javaClass.simpleName}: ${e.message ?: "启动失败"}"
            MineLog.w("MioDaemon", "启动后台保活通知失败：$msg", e)
            if (activeService === this) activeService = null
            releaseWakeLock()
            _state.value = DaemonState(running = false, lastError = msg)
            stopSelf()
            return START_NOT_STICKY
        }
        return if (persistent) START_STICKY else START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // 仅持久化常驻为真时才预约 2s 自恢复闹钟与 Watchdog，杜绝瞬态 AI 任务划卡后幽灵复活。
        if (!shouldPersistentlyKeepAlive(this)) return
        scheduleRestartAlarm(applicationContext)
        DaemonWatchdogScheduler.schedule(applicationContext)
    }

    override fun onDestroy() {
        if (activeService === this) activeService = null
        releaseWakeLock()
        if (_state.value.running) {
            _state.value = DaemonState(running = false, lastError = _state.value.lastError)
        }
        super.onDestroy()
    }

    internal fun stopDaemonForeground() {
        if (activeService === this) activeService = null
        releaseWakeLock()
        _state.value = DaemonState(running = false)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            .onFailure { MineLog.w("MioDaemon", "移除前台保活通知失败", it) }
        stopSelf()
    }

    private fun acquireWakeLock() {
        val current = wakeLock
        if (current != null && current.isHeld) {
            runCatching { current.acquire(WAKELOCK_TIMEOUT_MS) }
                .onFailure { MineLog.w("MioDaemon", "续期 PARTIAL_WAKE_LOCK 失败", it) }
            return
        }
        val pm = getSystemService(PowerManager::class.java) ?: return
        runCatching {
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Mio:ChannelDaemonWakeLock")
            lock.setReferenceCounted(false)
            lock.acquire(WAKELOCK_TIMEOUT_MS)
            wakeLock = lock
        }.onFailure { MineLog.w("MioDaemon", "申请 PARTIAL_WAKE_LOCK 失败", it) }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.takeIf { it.isHeld }?.release()
        }.onFailure { MineLog.w("MioDaemon", "释放 PARTIAL_WAKE_LOCK 失败", it) }
        wakeLock = null
    }

    private fun publishNotification(activeCount: Int, exposeLan: Boolean) {
        val workload = transientWorkload
        val notification = buildDaemonNotification(
            context = this,
            activeCount = activeCount,
            exposeLan = exposeLan,
            activeAiTasks = workload.aiTasks,
            activeBgJobs = workload.backgroundJobs,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val ACTION_RESTART = "com.mine.mio.ACTION_DAEMON_RESTART"
        private const val ACTION_STOP = "com.mine.mio.ACTION_DAEMON_STOP"
        private const val EXTRA_ACTIVE_COUNT = "active_count"
        private const val CHANNEL_ID = "mio_background_daemon"
        internal const val NOTIFICATION_GROUP = "mio_daemon_service"
        private const val NOTIFICATION_ID = 0x4D494F
        private const val PREFS_NAME = "mio_daemon_prefs"
        private const val KEY_SHOULD_RUN = "should_run"
        private const val KEY_ACTIVE_COUNT = "active_count"
        private const val RESTART_ALARM_REQ = 0x4D4950
        private const val WAKELOCK_TIMEOUT_MS = 12L * 60 * 60 * 1000
        private const val DEFAULT_TRANSIENT_STOP_DEBOUNCE_MS = 1_500L

        private data class TransientWorkload(
            val aiTasks: Int = 0,
            val backgroundJobs: Int = 0,
        ) {
            val hasAny: Boolean get() = aiTasks > 0 || backgroundJobs > 0
        }

        private fun mainLooperOrNull(): Looper? =
            runCatching { Looper.getMainLooper() }.getOrNull()

        private val mainHandler: Handler? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
            mainLooperOrNull()?.let(::Handler)
        }
        private val _state = MutableStateFlow(DaemonState())
        val state: StateFlow<DaemonState> = _state.asStateFlow()

        val isRunning: Boolean get() = _state.value.running

        @Volatile
        var lastActiveCount: Int = 0
            private set

        @Volatile
        private var lastExposeLan: Boolean = false

        @Volatile
        private var transientWorkload: TransientWorkload = TransientWorkload()

        @Volatile
        private var activeService: MioDaemonService? = null

        @Volatile
        internal var transientStopDebounceMsForTest: Long = DEFAULT_TRANSIENT_STOP_DEBOUNCE_MS

        private var pendingStopAppContext: Context? = null
        private val delayedTransientStopRunnable = Runnable {
            val app = pendingStopAppContext ?: return@Runnable
            pendingStopAppContext = null
            // 主线程防抖到期二次核验：若期间已有新回合或常驻通道开启，转为正常对账刷新，绝不误停服务。
            if (!shouldKeepAlive(app)) {
                DaemonWatchdogScheduler.cancel(app)
                if (isRunning) {
                    stopRunningService(app)
                }
            } else {
                reconcileOnMain(app)
            }
        }

        private fun runOnMainImmediate(block: () -> Unit) {
            val mainLooper = mainLooperOrNull()
            val handler = mainHandler
            if (mainLooper == null || handler == null || runCatching { Looper.myLooper() }.getOrNull() == mainLooper) {
                block()
            } else {
                handler.post(block)
            }
        }

        private fun cancelPendingTransientStop() {
            mainHandler?.removeCallbacks(delayedTransientStopRunnable)
            pendingStopAppContext = null
        }

        private fun scheduleTransientStopOnMain(app: Context) {
            val handler = mainHandler
            handler?.removeCallbacks(delayedTransientStopRunnable)
            pendingStopAppContext = app
            val delayMs = transientStopDebounceMsForTest.coerceAtLeast(0L)
            if (handler == null || delayMs == 0L) {
                delayedTransientStopRunnable.run()
            } else {
                handler.postDelayed(delayedTransientStopRunnable, delayMs)
            }
        }

        /** 持久化常驻判据：本机运行中通道插件数 > 0 或已开启本机局域网服务。 */
        fun shouldPersistentlyKeepAlive(context: Context): Boolean {
            val app = context.applicationContext
            if (app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SHOULD_RUN, false)) {
                return true
            }
            return com.mine.mio.server.LocalNodeServerConfigStore.readExposeLanFast(app)
        }

        fun hasTransientWorkload(): Boolean = transientWorkload.hasAny

        /** 总运行判据：纯内存瞬态负载或持久化常驻任一为真。 */
        fun shouldKeepAlive(context: Context): Boolean =
            hasTransientWorkload() || shouldPersistentlyKeepAlive(context)

        fun savedActiveCount(context: Context): Int =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_ACTIVE_COUNT, 0)

        /**
         * 同步嵌入式 Rust 内核纯内存瞬态工作负载（严禁写 mio_daemon_prefs 磁盘）：
         * - 原子状态在调用当下立即写入，确保 hasTransientWorkload() 跨线程实时可读；
         * - 实际 Service 启停与通知刷新统一收敛至主线程 Looper 串行执行；
         * - 瞬态归零且无常驻需求时经短暂防抖窗口二次核验后停服，防后台连续轮次 1 -> 0 -> 1 掉 FGS。
         */
        fun updateTransientWorkload(
            context: Context,
            activeTurns: Int,
            activeSubagents: Int,
            activeBackgroundJobs: Int,
        ) {
            val app = context.applicationContext
            transientWorkload = TransientWorkload(
                aiTasks = activeTurns.coerceAtLeast(0) + activeSubagents.coerceAtLeast(0),
                backgroundJobs = activeBackgroundJobs.coerceAtLeast(0),
            )
            runOnMainImmediate {
                val current = transientWorkload
                if (current.hasAny) {
                    cancelPendingTransientStop()
                    if (isRunning) {
                        notifyInPlace(app, lastActiveCount.coerceAtLeast(0), lastExposeLan, current)
                    } else {
                        startSafe(app, lastActiveCount.coerceAtLeast(0))
                    }
                } else if (shouldPersistentlyKeepAlive(app)) {
                    cancelPendingTransientStop()
                    reconcileOnMain(app)
                } else {
                    DaemonWatchdogScheduler.cancel(app)
                    if (isRunning) {
                        scheduleTransientStopOnMain(app)
                    }
                }
            }
        }

        internal fun resetTransientWorkloadForTest() {
            transientWorkload = TransientWorkload()
            transientStopDebounceMsForTest = DEFAULT_TRANSIENT_STOP_DEBOUNCE_MS
            runOnMainImmediate {
                cancelPendingTransientStop()
                activeService?.stopDaemonForeground()
                activeService = null
                lastActiveCount = 0
                lastExposeLan = false
                _state.value = DaemonState(running = false, lastError = null)
            }
        }

        internal fun formatNotificationText(
            activeCount: Int,
            exposeLan: Boolean,
            activeAiTasks: Int = 0,
            activeBgJobs: Int = 0,
        ): String {
            val segments = buildList {
                if (activeAiTasks > 0) add("正在执行 $activeAiTasks 项 AI 任务")
                if (activeBgJobs > 0) add("$activeBgJobs 个后台作业运行中")
                if (activeCount > 0) add("已托管 $activeCount 个后台扩展通道")
                if (exposeLan) {
                    add(if (isEmpty()) "本机局域网服务运行中" else "局域网服务运行中")
                }
            }
            return if (segments.isEmpty()) "后台服务运行中" else segments.joinToString(" · ")
        }

        internal fun buildDaemonNotification(
            context: Context,
            activeCount: Int,
            exposeLan: Boolean,
            activeAiTasks: Int = transientWorkload.aiTasks,
            activeBgJobs: Int = transientWorkload.backgroundJobs,
        ): Notification {
            val app = context.applicationContext
            val manager = app.getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "后台通道与保活服务",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "维持已启用的扩展插件通道、局域网服务与后台任务运行"
                setShowBadge(false)
            }
            manager?.createNotificationChannel(channel)
            val openIntent = Intent(app, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val contentPendingIntent = PendingIntent.getActivity(
                app,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val contentText = formatNotificationText(activeCount, exposeLan, activeAiTasks, activeBgJobs)
            return Notification.Builder(app, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle("Mio 后台服务运行中")
                .setContentText(contentText)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setGroup(NOTIFICATION_GROUP)
                .setContentIntent(contentPendingIntent)
                .build()
        }

        private fun notifyInPlace(
            app: Context,
            activeCount: Int,
            exposeLan: Boolean,
            workload: TransientWorkload = transientWorkload,
        ) {
            val manager = app.getSystemService(NotificationManager::class.java) ?: return
            runCatching {
                val notification = buildDaemonNotification(
                    context = app,
                    activeCount = activeCount,
                    exposeLan = exposeLan,
                    activeAiTasks = workload.aiTasks,
                    activeBgJobs = workload.backgroundJobs,
                )
                manager.notify(NOTIFICATION_ID, notification)
            }.onFailure { MineLog.w("MioDaemon", "原位刷新后台保活通知失败", it) }
        }

        fun ensureRunningIfNeeded(context: Context) {
            val app = context.applicationContext
            runOnMainImmediate {
                if (shouldKeepAlive(app) && !isRunning) {
                    cancelPendingTransientStop()
                    startSafe(app, savedActiveCount(app).coerceAtLeast(0))
                }
            }
        }

        fun sync(context: Context, activeCount: Int) {
            val app = context.applicationContext
            lastActiveCount = activeCount
            app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                putBoolean(KEY_SHOULD_RUN, activeCount > 0)
                putInt(KEY_ACTIVE_COUNT, activeCount)
            }
            reconcile(app)
        }

        /** 统一收敛通道插件计数、局域网开放与纯内存瞬态负载三类保活需求（主线程串行对账）。 */
        fun reconcile(context: Context) {
            val app = context.applicationContext
            runOnMainImmediate { reconcileOnMain(app) }
        }

        private fun reconcileOnMain(app: Context) {
            val activeCount = savedActiveCount(app).coerceAtLeast(0)
            val exposeLan = com.mine.mio.server.LocalNodeServerConfigStore.readExposeLanFast(app)
            lastActiveCount = activeCount
            lastExposeLan = exposeLan
            val persistent = shouldPersistentlyKeepAlive(app)
            if (persistent) {
                DaemonWatchdogScheduler.schedule(app)
            } else {
                DaemonWatchdogScheduler.cancel(app)
            }
            if (persistent || hasTransientWorkload()) {
                cancelPendingTransientStop()
                if (isRunning) {
                    notifyInPlace(app, activeCount, exposeLan, transientWorkload)
                } else {
                    startSafe(app, activeCount)
                }
            } else {
                cancelPendingTransientStop()
                if (isRunning) {
                    stopRunningService(app)
                }
            }
        }

        private fun stopRunningService(app: Context) {
            val svc = activeService
            if (svc != null) {
                svc.stopDaemonForeground()
            } else {
                _state.value = DaemonState(running = false)
            }
            runCatching { app.stopService(Intent(app, MioDaemonService::class.java)) }
                .onFailure { stopErr -> MineLog.w("MioDaemon", "停止保活服务失败", stopErr) }
        }

        fun startSafe(context: Context, activeCount: Int = savedActiveCount(context).coerceAtLeast(0)) {
            val app = context.applicationContext
            val intent = Intent(app, MioDaemonService::class.java)
                .putExtra(EXTRA_ACTIVE_COUNT, activeCount)
            runCatching {
                app.startForegroundService(intent)
            }.onFailure { e ->
                val msg = "${e.javaClass.simpleName}: ${e.message ?: "启动受限"}"
                MineLog.w("MioDaemon", "拉起后台保活服务受系统限制：$msg", e)
                _state.value = DaemonState(running = false, lastError = msg)
            }
        }

        fun scheduleRestartAlarm(context: Context, delayMs: Long = 2_000L) {
            val alarm = context.getSystemService(AlarmManager::class.java) ?: return
            val pi = PendingIntent.getBroadcast(
                context,
                RESTART_ALARM_REQ,
                Intent(context, DaemonBootReceiver::class.java).setAction(ACTION_RESTART),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            runCatching {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + delayMs, pi)
            }.onFailure { MineLog.w("MioDaemon", "预约自恢复闹钟失败", it) }
        }
    }
}
