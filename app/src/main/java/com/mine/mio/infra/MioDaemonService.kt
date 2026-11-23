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
import com.mine.mio.MainActivity
import com.mine.mio.R
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.runtime.ChannelHost
import org.koin.core.context.GlobalContext

// 强力后台保活前台服务：
// 当存在已启用的通道扩展插件时拉起（START_STICKY + stopWithTask=false + onTaskRemoved 自恢复 + Watchdog 巡检），
// 划掉前台卡片后仍维持后台运行，直至所有通道关闭或用户强行停止应用。
class MioDaemonService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            isRunning = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val activeCount = intent?.getIntExtra(EXTRA_ACTIVE_COUNT, lastActiveCount) ?: lastActiveCount
        lastActiveCount = activeCount
        if (!shouldKeepAlive(this) && activeCount <= 0) {
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            publishNotification(activeCount.coerceAtLeast(1))
            isRunning = true
            // 确保进程冷启拉起服务时通道宿主已完成惰性初始化。
            GlobalContext.getOrNull()?.get<ChannelHost>()
        } catch (e: Throwable) {
            MineLog.w("MioDaemon", "启动后台保活通知失败", e)
            isRunning = false
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!shouldKeepAlive(this)) return
        // 前台卡片被划掉时主动预约 2 秒后兜底拉活，配合 START_STICKY 与 Watchdog 保持后台运行。
        scheduleRestartAlarm(applicationContext)
        DaemonWatchdogScheduler.schedule(applicationContext)
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
    }

    private fun publishNotification(activeCount: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "后台通道与保活服务",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "维持已启用的扩展插件通道与后台任务运行"
                setShowBadge(false)
            }
            manager?.createNotificationChannel(channel)
        }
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
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Mio 后台服务运行中")
            .setContentText("已托管 $activeCount 个后台扩展通道")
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

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var lastActiveCount: Int = 0
            private set

        fun shouldKeepAlive(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SHOULD_RUN, false)

        fun savedActiveCount(context: Context): Int =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_ACTIVE_COUNT, 0)

        fun sync(context: Context, activeCount: Int) {
            val app = context.applicationContext
            lastActiveCount = activeCount
            val shouldRun = activeCount > 0
            app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SHOULD_RUN, shouldRun)
                .putInt(KEY_ACTIVE_COUNT, activeCount)
                .apply()

            if (shouldRun) {
                startSafe(app, activeCount)
                DaemonWatchdogScheduler.schedule(app)
            } else {
                DaemonWatchdogScheduler.cancel(app)
                if (isRunning) {
                    runCatching {
                        app.startService(Intent(app, MioDaemonService::class.java).setAction(ACTION_STOP))
                    }
                }
            }
        }

        fun startSafe(context: Context, activeCount: Int = savedActiveCount(context).coerceAtLeast(1)) {
            val app = context.applicationContext
            val intent = Intent(app, MioDaemonService::class.java)
                .putExtra(EXTRA_ACTIVE_COUNT, activeCount)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    app.startForegroundService(intent)
                } else {
                    app.startService(intent)
                }
            }.onFailure { e ->
                MineLog.w("MioDaemon", "拉起后台保活服务受系统限制，待 Watchdog 重试", e)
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
