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
import android.os.IBinder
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
// 当存在已启用的通道扩展插件时拉起（specialUse 前台服务 + 单色矢量小图标 + PARTIAL_WAKE_LOCK + START_STICKY +
// stopWithTask=false + onTaskRemoved 自恢复 + Watchdog 巡检），防止退后台/息屏后被 Android 15/16 Cached App Freezer 冻结断网。
class MioDaemonService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            releaseWakeLock()
            _state.value = DaemonState(running = false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val activeCount = intent?.getIntExtra(EXTRA_ACTIVE_COUNT, lastActiveCount) ?: lastActiveCount
        lastActiveCount = activeCount
        val exposeLan = com.mine.mio.server.LocalNodeServerConfigStore.readExposeLanFast(this)
        if (!shouldKeepAlive(this) && activeCount <= 0 && !exposeLan) {
            // 若经 startForegroundService 拉起但竞态下已无需保活，先满足 Android 8-16 startForeground 契约再立即退出，避免 ForegroundServiceDidNotStartInTimeException。
            runCatching {
                publishNotification(0, false)
                stopForeground(STOP_FOREGROUND_REMOVE)
            }
            releaseWakeLock()
            _state.value = DaemonState(running = false)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            publishNotification(activeCount, exposeLan)
            acquireWakeLock()
            _state.value = DaemonState(running = true, lastError = null)
        } catch (e: Throwable) {
            val msg = "${e.javaClass.simpleName}: ${e.message ?: "启动失败"}"
            MineLog.w("MioDaemon", "启动后台保活通知失败：$msg", e)
            releaseWakeLock()
            _state.value = DaemonState(running = false, lastError = msg)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!shouldKeepAlive(this)) return
        scheduleRestartAlarm(applicationContext)
        DaemonWatchdogScheduler.schedule(applicationContext)
    }

    override fun onDestroy() {
        releaseWakeLock()
        if (_state.value.running) {
            _state.value = DaemonState(running = false, lastError = _state.value.lastError)
        }
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        val current = wakeLock
        if (current != null && current.isHeld) {
            runCatching { current.acquire(WAKELOCK_TIMEOUT_MS) }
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
        }
        wakeLock = null
    }

    private fun publishNotification(activeCount: Int, exposeLan: Boolean) {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "后台通道与保活服务",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "维持已启用的扩展插件通道、局域网服务与后台任务运行"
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
        val contentText = formatNotificationText(activeCount, exposeLan)
        // 必须用单色扁平矢量资源（ic_launcher_monochrome），禁止传 adaptive-icon mipmap（Android 14+ 会导致通知构建失败）。
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Mio 后台服务运行中")
            .setContentText(contentText)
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
        const val ACTION_RESTART = "com.mine.mio.ACTION_DAEMON_RESTART"
        private const val ACTION_STOP = "com.mine.mio.ACTION_DAEMON_STOP"
        private const val EXTRA_ACTIVE_COUNT = "active_count"
        private const val CHANNEL_ID = "mio_background_daemon"
        private const val NOTIFICATION_ID = 0x4D494F
        private const val PREFS_NAME = "mio_daemon_prefs"
        private const val KEY_SHOULD_RUN = "should_run"
        private const val KEY_ACTIVE_COUNT = "active_count"
        private const val RESTART_ALARM_REQ = 0x4D4950
        private const val WAKELOCK_TIMEOUT_MS = 12L * 60 * 60 * 1000

        private val _state = MutableStateFlow(DaemonState())
        val state: StateFlow<DaemonState> = _state.asStateFlow()

        val isRunning: Boolean get() = _state.value.running

        @Volatile
        var lastActiveCount: Int = 0
            private set

        fun shouldKeepAlive(context: Context): Boolean {
            val app = context.applicationContext
            if (app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SHOULD_RUN, false)) {
                return true
            }
            return com.mine.mio.server.LocalNodeServerConfigStore.readExposeLanFast(app)
        }

        fun savedActiveCount(context: Context): Int =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_ACTIVE_COUNT, 0)

        internal fun formatNotificationText(activeCount: Int, exposeLan: Boolean): String = when {
            activeCount > 0 && exposeLan -> "已托管 $activeCount 个后台扩展通道 · 局域网服务运行中"
            exposeLan -> "本机局域网服务运行中"
            activeCount > 0 -> "已托管 $activeCount 个后台扩展通道"
            else -> "后台服务运行中"
        }

        fun ensureRunningIfNeeded(context: Context) {
            if (shouldKeepAlive(context) && !isRunning) {
                startSafe(context, savedActiveCount(context).coerceAtLeast(0))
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

        /** 统一收敛通道插件计数与主进程局域网开放两类保活需求，互不覆盖。 */
        fun reconcile(context: Context) {
            val app = context.applicationContext
            val activeCount = savedActiveCount(app)
            lastActiveCount = activeCount
            if (shouldKeepAlive(app)) {
                startSafe(app, activeCount)
                DaemonWatchdogScheduler.schedule(app)
            } else {
                DaemonWatchdogScheduler.cancel(app)
                if (isRunning) {
                    val stopIntent = Intent(app, MioDaemonService::class.java).setAction(ACTION_STOP)
                    runCatching {
                        app.startService(stopIntent)
                    }.onFailure { err ->
                        MineLog.w("MioDaemon", "通过 ACTION_STOP 停止保活服务受限，回退 stopService", err)
                        runCatching { app.stopService(Intent(app, MioDaemonService::class.java)) }
                            .onFailure { stopErr -> MineLog.w("MioDaemon", "回退 stopService 失败", stopErr) }
                    }
                }
            }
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
