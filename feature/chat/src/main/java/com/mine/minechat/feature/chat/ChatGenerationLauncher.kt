package com.mine.minechat.feature.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * 生成协程的登记 / 终态清理 / 错误投递。
 *
 * 它是「在飞生成」的**生命周期**那一半（令牌 → Job → 终局），[ChatTimelineWriter] 是内容那一半
 * （令牌 → 在飞态/落库）。两者都以 [LiveGeneration.replyId] 为句柄，宿主把二者串起来。
 *
 * 失败投递在本类收口（[runFor]）：看得见该会话 → 底部 Snackbar；看不见（退后台 / 在 Home / 在别的会话）
 * → 交给 [onFailure]（宿主接 Phase 2 的失败通知）——宿主上提进程级后「生成在无 UI 时失败」成为常态，
 * 而 `MutableSharedFlow(extraBufferCapacity)` 无订阅者时**静默丢事件**，不能只靠事件总线。
 * 正常终局的完成通知不在这里（判据是「内容真的落库」，挂在 [ChatTimelineWriter.persistReply] 一侧）。
 */
internal class ChatGenerationLauncher(
    private val scope: CoroutineScope,
    private val writer: ChatTimelineWriter,
    private val uiState: MutableStateFlow<ChatUiState>,
    /** 生成失败且用户看不见该会话时的投递口（宿主注入：失败通知）。 */
    private val onFailure: (sessionId: String, text: String) -> Unit,
) {

    /** 生成 Job 表（键 = 令牌）：**支持跨会话并发**（对齐 MR，多个会话可同时生成）；「停止」只取消当前显示会话那条。 */
    private val jobs = mutableMapOf<String, Job>()

    /**
     * 启动一次会话内生成：登记 Job（供「停止」取消）并保证**所有**终局（成功/失败/取消/早退）都
     * 摘掉在飞态与 Job（幂等：落库路径已摘过，这里只兜取消与全空不落库的路径）。
     */
    fun launch(token: String, block: suspend () -> Unit): Job {
        val job = scope.launch {
            try {
                block()
            } finally {
                writer.remove(token)
                // 令牌（replyId）进程内唯一 ⇒ 只会摘掉自己那条，无须比对身份
                jobs.remove(token)
            }
        }
        jobs[token] = job
        // Main.immediate：block 若全程无挂起，会在上面 launch 内同步跑完（其 finally 早于下面这行登记）
        // ⇒ 补一次收尾，避免表里残留一个已完成的 Job
        if (job.isCompleted) jobs.remove(token)
        return job
    }

    /**
     * 生成协程体的错误兜底：CancellationException 原样上抛（停止收尾——用户自己按的停止，
     * **不响通知**），其余按文案分类映射后交给 [onFailure]（看得见 → Snackbar；看不见 → 失败通知）。
     * 在飞态与标志位不在本函数处理（见 [launch] 的 finally 与宿主派生流）。
     */
    suspend fun runFor(sessionId: String, block: suspend () -> Unit) {
        runCatching { block() }.onFailure { e ->
            if (e is CancellationException) throw e
            onFailure(sessionId, generationErrorText(e))
        }
    }

    /**
     * 停止生成：只取消**当前显示会话**那条（其他会话的生成不受影响）。
     * 在飞态不在这里摘除——取消后生成管线的 `NonCancellable` 半截落库要先跑完，摘除交 [launch] 的
     * `finally`（幂等），此后 `generating` 由宿主派生流自动熄灭。
     */
    fun cancelCurrent() {
        val live = writer.liveFor(uiState.value.sessionId) ?: return
        jobs.remove(live.replyId)?.cancel()
    }

    /**
     * 删除会话用：取消该会话**全部**在飞生成并返回 Job 供调用方 join。
     * 必须 join 后再删库——生成管线的取消分支会 `NonCancellable` 落半截内容，
     * 不等它跑完就删行，迟到写会撞 FK（原 bug 的根因之一）。
     */
    fun cancelForSession(sessionId: String): List<Job> {
        val tokens = writer.liveTokensFor(sessionId)
        return tokens.mapNotNull { token -> jobs[token]?.also { it.cancel() } }
    }
}