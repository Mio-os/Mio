package com.mine.minechat.core.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

// 视觉通道前台服务（M2 T2.1）：持有 MediaProjection 生命周期（Android 14+ 要求授权后以
// mediaProjection 前台服务承载）；onStartCommand 先 startForeground 再建投影（API 34+ 顺序铁律）。
// 进程死 = 授权失效，下次截图前需在 Mobile use 设置页重新授权。
class MobileCaptureService : Service(), KoinComponent {

    private val capture by inject<MobileCapture>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DATA)
        }
        startForegroundCompat()
        if (resultCode == 0 || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val projection = runCatching {
            getSystemService(MediaProjectionManager::class.java).getMediaProjection(resultCode, data)
        }.getOrNull()
        if (projection == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        capture.attach(this, projection)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        capture.release()
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "屏幕截图服务", NotificationManager.IMPORTANCE_LOW),
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("MineChat 自动化操控")
            .setContentText("视觉通道运行中（Agent 可截取屏幕）")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        private const val CHANNEL_ID = "mobile_capture"
        private const val NOTIFICATION_ID = 2001
    }
}
