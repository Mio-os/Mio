package com.mine.minechat.feature.chat.notify

import android.annotation.SuppressLint
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.ChatSessionNavigator
import com.mine.minechat.feature.chat.ChatUiState
import com.mine.minechat.feature.chat.LiveGeneration
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.isGeneratingFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 生成通知。
 *
 * **两条渠道**（minSdk 26 ⇒ 渠道必需，无版本判断；重复创建幂等）：
 *  - [CHANNEL_PROGRESS]（LOW + 静默 + ongoing + 只响一次 + 进度条，**固定 id 一条聚合**）：
 *    「有生成在飞 **且** App 不在前台」时才在，回前台 / 全部结束即撤——前台盯着屏幕时不该被通知打扰。
 *  - [CHANNEL_DONE]（DEFAULT + autoCancel，id = [DONE_ID_BASE] + sessionId.hashCode()）：完成 / 失败各一条，
 *    不同会话互不覆盖。
 *
 * **抑制条件（用户裁定，逐字）**：完成通知**只在「App 在前台 && 聊天页在屏 && 选中的就是该会话」时不发**——
 * 即 [isViewing]。在 Home / 设置 / 别的会话完成 → 照发。
 *
 * **5s 宽限**（对齐 MR 通知防抖）：完成通知延迟 [DONE_GRACE_MS] 投递，期内用户已切回该会话、或该会话
 * 又起了新生成 ⇒ 撤销（A→B→A 快切不闪通知）；确实不在看则宽限期后照发。
 *
 * **点击回跳**：[contentIntent] 用 `data`（`minechat://chat/{sid}`）区分会话——`PendingIntent.filterEquals`
 * 含 data ⇒ 同一 requestCode 的多个 PendingIntent 不会互踩；深链消费见 [ChatSessionNavigator]。
 *
 * 线程契约：全部成员仅主线程访问（宿主 scope = `Main.immediate`；`attachUi/detachUi` 来自组合）。
 * 通知开关关闭 / 未授权时一律静默跳过（[canNotify]），不抛异常、不打扰。
 */
internal class ChatGenerationNotifier(
    private val app: Application,
    private val foreground: AppForegroundTracker,
    /** 宿主的在飞生成注册表（判断「全局有无生成在飞」与「该会话是否又起了新生成」）。 */
    private val live: StateFlow<Map<String, LiveGeneration>>,
    /** 宿主的 UI 状态基底（取当前显示会话 id）。 */
    private val uiState: StateFlow<ChatUiState>,
    private val scope: CoroutineScope,
) {

    private val manager = NotificationManagerCompat.from(app)

    /** 聊天页是否在屏（[com.mine.minechat.feature.chat.ChatScreen] 的 DisposableEffect 维护；进 Home 真换页即 false）。 */
    private val uiAttached = MutableStateFlow(false)

    /** 用户**正看着**的会话（前台 + 聊天页在屏 + 它正被选中）；null = 没在看任何会话。 */
    private val viewingSession: StateFlow<String?> = combine(
        uiState.map { it.sessionId },
        uiAttached,
        foreground.isForeground,
    ) { sessionId, attached, foregrounded -> sessionId.takeIf { attached && foregrounded } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** 待投递的完成通知（会话 id → Job），见 [notifyDone]。 */
    private val pendingDone = mutableMapOf<String, Job>()

    private var progressShown = false

    init {
        createChannels()
        scope.launch { watchProgress() }
        // 某会话被「看着」= 视同已读：撤掉它的完成通知（含宽限期内未投递的那条）
        scope.launch { viewingSession.collect { sid -> if (sid != null) cancelDone(sid) } }
    }

    /** 聊天页在屏（ChatScreen 进入组合）。 */
    fun attachUi() {
        uiAttached.value = true
    }

    /** 聊天页离屏（进 Home 真换页 / 页面销毁）。 */
    fun detachUi() {
        uiAttached.value = false
    }

    /** 用户是否正看着该会话：看得见 → 错误走底部 Snackbar；看不见 → 才值得响通知。 */
    fun isViewing(sessionId: String?): Boolean = sessionId != null && viewingSession.value == sessionId

    /**
     * 生成正常收尾（内容已落库）→ 完成通知。由 [com.mine.minechat.feature.chat.ChatTimelineWriter] 的
     * 落库收尾调用（**唯一**终局判据 = 内容真的进了库，取消/早退不响）。
     */
    fun notifyDone(sessionId: String, parts: List<ChatMessagePart>) {
        pendingDone.remove(sessionId)?.cancel()
        if (isViewing(sessionId)) return
        pendingDone[sessionId] = scope.launch {
            delay(DONE_GRACE_MS)
            pendingDone.remove(sessionId)
            // 宽限期内用户已切回该会话 / 该会话又起了新生成 ⇒ 这条完成通知已过时
            if (isViewing(sessionId) || live.value.isGeneratingFor(sessionId)) return@launch
            postDone(sessionId, app.getString(R.string.chat_notify_done_title), previewOf(parts))
        }
    }

    /** 生成失败且用户看不见该会话 → 失败通知（看得见时调用方走 Snackbar，见 [isViewing]）。 */
    fun notifyFailure(sessionId: String?, text: String) {
        Log.w(TAG, "[生成失败·无人在看] sessionId=$sessionId text=$text")
        postDone(sessionId, app.getString(R.string.chat_notify_failed_title), text)
    }

    // —— 进度条（聚合一条）——

    private suspend fun watchProgress() {
        combine(live, foreground.isForeground) { generations, foregrounded ->
            (generations.isNotEmpty() && !foregrounded) to generations.values.firstOrNull()?.sessionId
        }
            .distinctUntilChanged()
            .collect { (show, sessionId) ->
                // 逐字流式会高频改写 live：只在「该不该出」翻转时才动通知（notify 是跨进程调用，别每 token 打一次）
                if (show == progressShown) return@collect
                progressShown = show
                if (show) postProgress(sessionId) else manager.cancel(ID_PROGRESS)
            }
    }

    // canNotify() 已做 POST_NOTIFICATIONS 运行时检查（未授权静默跳过）；lint 数据流看不到该守卫。
    @SuppressLint("MissingPermission")
    private fun postProgress(sessionId: String?) {
        if (!canNotify()) return
        val notification = NotificationCompat.Builder(app, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_chat_notification)
            .setContentTitle(app.getString(R.string.chat_notify_progress_title))
            .setContentText(app.getString(R.string.chat_notify_progress_text))
            .setContentIntent(contentIntent(sessionId))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setProgress(0, 0, true)
            .build()
        runCatching { manager.notify(ID_PROGRESS, notification) }.onFailure { Log.w(TAG, "进度通知投递失败：$it") }
    }

    // —— 完成 / 失败（按会话一条）——

    // 同上：canNotify() 守卫。
    @SuppressLint("MissingPermission")
    private fun postDone(sessionId: String?, title: String, text: String) {
        if (!canNotify()) return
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
        runCatching { manager.notify(doneId(sessionId), notification) }.onFailure { Log.w(TAG, "完成通知投递失败：$it") }
    }

    private fun cancelDone(sessionId: String) {
        pendingDone.remove(sessionId)?.cancel()
        manager.cancel(doneId(sessionId))
    }

    /** 会话删除：撤掉它可能残留的完成/失败通知（进度通知随在飞 live 清空由 [watchProgress] 收口）。 */
    fun cancelForSession(sessionId: String) {
        cancelDone(sessionId)
    }

    // —— 基建 ——

    private fun createChannels() {
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PROGRESS,
                app.getString(R.string.chat_notify_channel_progress),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { setShowBadge(false) },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DONE,
                app.getString(R.string.chat_notify_channel_done),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
    }

    /**
     * 点击回跳意图：带会话 id 的深链（`minechat://chat/{sid}`，manifest 过滤器收在 MainActivity 上）
     * → `onNewIntent` → 导航壳落聊天页并选中该会话。无会话（新会话槽位尚未落库）→ 退回「打开 App」。
     * ⚠ 目标 Activity 用 `setPackage` 隐式解析，**不 import app 模块的 MainActivity**（feature → app 是红线）。
     */
    private fun contentIntent(sessionId: String?): PendingIntent {
        val intent = if (sessionId.isNullOrBlank()) {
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
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun canNotify(): Boolean = NotificationManagerCompat.from(app).areNotificationsEnabled()

    private fun doneId(sessionId: String?): Int = DONE_ID_BASE + (sessionId?.hashCode() ?: 0)

    /** 通知正文预览：取最后一段正文分片，折叠换行后截断（无正文 → 兜底「点按查看」）。 */
    private fun previewOf(parts: List<ChatMessagePart>): String {
        val content = parts.asReversed()
            .firstNotNullOfOrNull { (it as? ChatMessagePart.Text)?.content?.takeIf { c -> c.isNotBlank() } }
            ?: return app.getString(R.string.chat_notify_done_text)
        return content.replace(WHITESPACE, " ").trim().take(PREVIEW_MAX_CHARS)
    }

    private companion object {
        const val TAG = "MineChat"
        const val CHANNEL_PROGRESS = "chat_generation_progress"
        const val CHANNEL_DONE = "chat_generation_done"
        // 进度条固定 id（一条聚合）；完成通知从 BASE 起按会话取 id，两段永不交叉
        const val ID_PROGRESS = 1
        const val DONE_ID_BASE = 1000
        const val DONE_GRACE_MS = 5_000L
        const val PREVIEW_MAX_CHARS = 80
        val WHITESPACE = Regex("\\s+")
    }
}