package com.mine.mio.notify

import android.annotation.SuppressLint
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.mine.mio.R
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.style.StylePack
import com.mine.mio.core.designsystem.theme.style.StyleResolver
import com.mine.mio.core.domain.tool.ToolApprovalRequest
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.chat.ChatSessionNavigator
import kotlinx.coroutines.CoroutineScope

internal data class NotificationAccentColors(
    val brandArgb: Int,
    val dangerArgb: Int,
)

/** 通知栏前景强调色唯一解析咽喉：严格经激活 [StylePack] + [StyleResolver.resolve] 派生 `primary`/`error`。 */
internal fun resolveNotificationAccentColors(
    pack: StylePack,
    baseInput: BaseColorInput,
    rawTuning: Map<String, StyleTuningValue> = emptyMap(),
): NotificationAccentColors {
    val resolved = StyleResolver.resolve(
        pack = pack,
        rawTuning = rawTuning,
        baseInput = baseInput,
        allowGlass = false,
    )
    val scheme = resolved.colors.colorScheme
    return NotificationAccentColors(
        brandArgb = scheme.primary.toArgb(),
        dangerArgb = scheme.error.toArgb(),
    )
}

interface AgentLiveUpdateSink {
    fun canNotify(): Boolean
    fun postLive(model: LiveNotificationModel, shouldAlert: Boolean)
    fun postCompleted(sessionId: String, meta: LiveSessionMeta, preview: String)
    fun cancelLive()
    fun cancelCompleted(sessionId: String)
}

// Android 16 原生 Live Updates 与降级通知渲染器（无 RemoteViews / 无 colorized，严守推广资格红线）。
internal class AgentLiveUpdateRenderer(
    private val app: Application,
    private val scope: CoroutineScope,
    private val resolveAccentColors: () -> NotificationAccentColors,
    private val onAvatarLoaded: () -> Unit = {},
) : AgentLiveUpdateSink {

    private val manager = NotificationManagerCompat.from(app)
    private val avatars = AgentLiveUpdateAvatarCache(scope, onAvatarLoaded)

    init {
        createChannels()
    }

    fun clearAvatarCache() = avatars.clear()

    override fun canNotify(): Boolean = manager.areNotificationsEnabled()

    @SuppressLint("MissingPermission")
    override fun postLive(model: LiveNotificationModel, shouldAlert: Boolean) {
        if (!canNotify()) return
        val avatar = avatars.resolve(model.avatarPath)
        val notification = buildLiveNotification(model, shouldAlert, avatar)
        runCatching { manager.notify(ID_LIVE_UPDATE, notification) }
            .onFailure { MineLog.w(TAG, "流体云通知投递失败", it) }
    }

    @SuppressLint("MissingPermission")
    override fun postCompleted(sessionId: String, meta: LiveSessionMeta, preview: String) {
        if (!canNotify()) return
        val assistant = meta.assistantName.ifBlank { "Mio" }
        val avatar = avatars.resolve(meta.avatarPath)
        val colors = resolveAccentColors()
        val builder = NotificationCompat.Builder(app, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_live_update_small)
            .setContentTitle("$assistant · 回复已完成")
            .setContentText(preview)
            .setStyle(NotificationCompat.BigTextStyle().bigText(preview))
            .setContentIntent(sessionIntent(sessionId))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setColor(colors.brandArgb)
        if (avatar != null) builder.setLargeIcon(avatar)
        runCatching { manager.notify(doneId(sessionId), builder.build()) }
            .onFailure { MineLog.w(TAG, "完成通知投递失败", it) }
    }

    override fun cancelLive() {
        manager.cancel(ID_LIVE_UPDATE)
    }

    override fun cancelCompleted(sessionId: String) {
        manager.cancel(doneId(sessionId))
    }

    private fun buildLiveNotification(
        model: LiveNotificationModel,
        shouldAlert: Boolean,
        avatar: Bitmap?,
    ): Notification {
        val colors = resolveAccentColors()
        val isAttentionStage = model.stage == LiveStage.AWAITING_APPROVAL || model.stage == LiveStage.AWAITING_QUESTION
        val channelId = if (isAttentionStage) CHANNEL_APPROVAL_ALERT else CHANNEL_LIVE_UPDATE
        val builder = NotificationCompat.Builder(app, channelId)
            .setSmallIcon(R.drawable.ic_live_update_small)
            .setContentTitle(model.title)
            .setContentText(model.bodyText)
            .setContentIntent(sessionIntent(model.sessionId))
            .setDeleteIntent(actionBroadcast(AgentLiveUpdateActionReceiver.ACTION_DISMISSED, model.sessionId))
            .setOngoing(true)
            .setOnlyAlertOnce(!shouldAlert)
            .setShowWhen(false)
            .setColor(accentColorFor(model.stage, colors))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setCategory(if (isAttentionStage) NotificationCompat.CATEGORY_STATUS else NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(if (isAttentionStage) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setRequestPromotedOngoing(true)

        model.subText?.takeIf(String::isNotBlank)?.let(builder::setSubText)
        if (avatar != null) builder.setLargeIcon(avatar)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            builder.setShortCriticalText(model.chipText)
        }

        when (model.stage) {
            LiveStage.AWAITING_APPROVAL -> {
                val approval = model.approval
                if (approval != null) {
                    builder.setStyle(NotificationCompat.BigTextStyle().bigText(formatApprovalBody(approval, colors)))
                    builder.setPublicVersion(buildPrivatePlaceholder(model.title, "有待审批的工具调用，解锁后查看"))
                    attachApprovalActions(builder, model.sessionId, approval)
                }
            }
            LiveStage.AWAITING_QUESTION -> {
                builder.setStyle(NotificationCompat.BigTextStyle().bigText(model.bodyText))
                builder.setPublicVersion(buildPrivatePlaceholder(model.title, "有等待回答的交互请求，解锁后查看"))
                builder.addAction(0, "前往回答", sessionIntent(model.sessionId))
            }
            LiveStage.PREPARING,
            LiveStage.RETRYING,
            LiveStage.THINKING,
            LiveStage.TOOL,
            LiveStage.WRITING,
            -> {
                applyProgressPresentation(builder, model, colors)
                if (model.canStop) {
                    builder.addAction(
                        0,
                        "停止",
                        actionBroadcast(AgentLiveUpdateActionReceiver.ACTION_STOP, model.sessionId),
                    )
                }
            }
        }
        return builder.build()
    }

    private fun applyProgressPresentation(
        builder: NotificationCompat.Builder,
        model: LiveNotificationModel,
        colors: NotificationAccentColors,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            // 极简单一主色进度轨（无杂色分段、无圆点与游标贴纸，贴合系统流体云观感）
            val style = NotificationCompat.ProgressStyle()
                .setProgress(model.progress.coerceIn(0, LiveUpdateDerivation.PROGRESS_MAX))
                .setStyledByProgress(true)
                .setProgressSegments(
                    listOf(
                        NotificationCompat.ProgressStyle.Segment(LiveUpdateDerivation.PROGRESS_MAX)
                            .setColor(colors.brandArgb),
                    ),
                )
            builder.setStyle(style)
        } else {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(model.bodyText))
            builder.setProgress(LiveUpdateDerivation.PROGRESS_MAX, model.progress, false)
        }
    }

    private fun attachApprovalActions(
        builder: NotificationCompat.Builder,
        sessionId: String,
        approval: ToolApprovalRequest,
    ) {
        builder.addAction(
            0,
            "拒绝",
            approvalBroadcast(
                action = AgentLiveUpdateActionReceiver.ACTION_DENY,
                sessionId = sessionId,
                requestId = approval.id,
                rememberPattern = null,
                slot = 1,
            ),
        )
        builder.addAction(
            0,
            "允许一次",
            approvalBroadcast(
                action = AgentLiveUpdateActionReceiver.ACTION_APPROVE_ONCE,
                sessionId = sessionId,
                requestId = approval.id,
                rememberPattern = null,
                slot = 2,
            ),
        )
        approval.rememberOption?.let { option ->
            val label = option.label.takeIf { it.isNotBlank() && it.length <= 10 } ?: "本会话允许"
            builder.addAction(
                0,
                label,
                approvalBroadcast(
                    action = AgentLiveUpdateActionReceiver.ACTION_APPROVE_REMEMBER,
                    sessionId = sessionId,
                    requestId = approval.id,
                    rememberPattern = option.pattern,
                    slot = 3,
                ),
            )
        }
    }

    private fun formatApprovalBody(approval: ToolApprovalRequest, colors: NotificationAccentColors): CharSequence {
        val sb = SpannableStringBuilder()
        val label = LiveUpdateDerivation.friendlyToolName(approval.toolName)
        val header = if (label == approval.toolName) "工具：$label" else "$label（${approval.toolName}）"
        sb.append(header)
        sb.setSpan(StyleSpan(Typeface.BOLD), 0, header.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        approval.riskWarning?.takeIf(String::isNotBlank)?.let { warning ->
            sb.append('\n')
            val start = sb.length
            sb.append("风险：$warning")
            sb.setSpan(ForegroundColorSpan(colors.dangerArgb), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val cmd = LiveUpdateDerivation.compactPreview(approval.displayText, 240, tail = false)
        if (cmd.isNotBlank()) {
            sb.append('\n')
            val start = sb.length
            sb.append(cmd)
            sb.setSpan(TypefaceSpan("monospace"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private fun buildPrivatePlaceholder(title: String, text: String): Notification =
        NotificationCompat.Builder(app, CHANNEL_APPROVAL_ALERT)
            .setSmallIcon(R.drawable.ic_live_update_small)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setShowWhen(false)
            .build()

    private fun sessionIntent(sessionId: String): PendingIntent {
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

    private fun actionBroadcast(action: String, sessionId: String): PendingIntent {
        val intent = Intent(app, AgentLiveUpdateActionReceiver::class.java).apply {
            this.action = action
            putExtra(AgentLiveUpdateActionReceiver.EXTRA_SESSION_ID, sessionId)
        }
        return PendingIntent.getBroadcast(
            app,
            action.hashCode() xor sessionId.hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun approvalBroadcast(
        action: String,
        sessionId: String,
        requestId: String,
        rememberPattern: String?,
        slot: Int,
    ): PendingIntent {
        val intent = Intent(app, AgentLiveUpdateActionReceiver::class.java).apply {
            this.action = action
            putExtra(AgentLiveUpdateActionReceiver.EXTRA_SESSION_ID, sessionId)
            putExtra(AgentLiveUpdateActionReceiver.EXTRA_REQUEST_ID, requestId)
            if (rememberPattern != null) {
                putExtra(AgentLiveUpdateActionReceiver.EXTRA_REMEMBER_PATTERN, rememberPattern)
            }
        }
        val requestCode = (requestId.hashCode() * 31 + slot) and 0x7FFF_FFFF
        return PendingIntent.getBroadcast(
            app,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun createChannels() {
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_LIVE_UPDATE,
                "实时进度（流体云）",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_APPROVAL_ALERT,
                "后台工具审批",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                enableVibration(true)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DONE,
                "回复完成通知",
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
    }

    internal fun accentColorFor(stage: LiveStage): Int =
        accentColorFor(stage, resolveAccentColors())

    private fun accentColorFor(stage: LiveStage, colors: NotificationAccentColors): Int = when (stage) {
        LiveStage.AWAITING_APPROVAL -> colors.dangerArgb
        else -> colors.brandArgb
    }

    companion object {
        private const val TAG = "AgentLiveUpdate"
        const val CHANNEL_LIVE_UPDATE = "agent_live_update"
        const val CHANNEL_APPROVAL_ALERT = "agent_approval_alert"
        const val CHANNEL_DONE = "chat_generation_done"

        // 与原 ChatGenerationNotifier 保持同号段：进行中固定 1，完成态从 1000 起按会话哈希派生（聊天页打开即自动清）。
        const val ID_LIVE_UPDATE = 1
        const val DONE_ID_BASE = 1000

        fun doneId(sessionId: String): Int = DONE_ID_BASE + sessionId.hashCode()
    }
}
