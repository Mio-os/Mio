package com.mine.mio.feature.chat.notify

import android.annotation.SuppressLint
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.chat.ChatSessionNavigator
import com.mine.mio.feature.chat.R

// 轻量系统失败通知投递器：不依赖 ChatGenerationHost，在 App 启动期即可投递后台/非当前会话失败通知。
// 使用按 (sessionId, runId) 派生的稳定通知 ID，避免重复调用堆叠多条通知。
internal class ChatFailureNotificationPoster(
    private val app: Application,
) {
    private val manager = NotificationManagerCompat.from(app)

    init {
        createDoneChannel()
    }

    @SuppressLint("MissingPermission")
    fun postFailure(sessionId: String, runId: String, text: String): Boolean {
        if (!manager.areNotificationsEnabled()) {
            MineLog.w(TAG, "失败通知未投递（系统通知权限关闭）sessionId=$sessionId runId=$runId")
            return false
        }
        val title = app.getString(R.string.chat_notify_failed_title)
        val notification = NotificationCompat.Builder(app, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_chat_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(contentIntent(sessionId))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()
        return runCatching {
            manager.notify(stableFailureId(sessionId, runId), notification)
            true
        }.onFailure {
            MineLog.w(TAG, "失败通知投递异常 sessionId=$sessionId runId=$runId", it)
        }.getOrDefault(false)
    }

    private fun createDoneChannel() {
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DONE,
                app.getString(R.string.chat_notify_channel_done),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
    }

    private fun contentIntent(sessionId: String): PendingIntent {
        val intent = if (sessionId.isBlank()) {
            app.packageManager.getLaunchIntentForPackage(app.packageName)
                ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName)
        } else {
            Intent(Intent.ACTION_VIEW, ChatSessionNavigator.sessionUri(sessionId)).setPackage(app.packageName)
        }
        intent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP,
        )
        return PendingIntent.getActivity(
            app,
            sessionId.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    internal companion object {
        private const val TAG = "ChatFailureNotify"
        private const val CHANNEL_DONE = "chat_generation_done"
        private const val FAILURE_ID_BASE = 200_000

        // 同一终态（sessionId + runId）映射为稳定 ID；与完成通知段（1000+）分离。
        fun stableFailureId(sessionId: String, runId: String): Int =
            FAILURE_ID_BASE + ((sessionId.hashCode() * 31 + runId.hashCode()) and 0x0FFF_FFFF)
    }
}
