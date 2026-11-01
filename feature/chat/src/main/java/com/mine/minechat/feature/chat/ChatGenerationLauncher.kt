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
    /** 打断式转向：把待发插话当作新一轮的用户输入发出去（宿主接发送链路）。 */
    private val onRedirect: (text: String) -> Unit = {},
    /** 执行权归属（T1.4a）：一轮生成的 job 由内核持有，本类只做等待与终态清理。 */
    private val kernel: com.mine.minechat.core.kernel.AgentKernel<TurnJob> = turnJobKernel(scope),
) {

    /** 生成 Job 表（键 = 令牌）：**支持跨会话并发**（对齐 MR，多个会话可同时生成）；「停止」只取消当前显示会话那条。 */
    private val jobs = mutableMapOf<String, Job>()
    /** 令牌 → 内核 runId（取消要走内核，不能只 cancel 等待协程）。 */
    private val runs = mutableMapOf<String, com.mine.minechat.core.kernel.RunId>()

    /**
     * 启动一次会话内生成：**交给内核排队与调度**，本地只保留一个「等待终局」的 Job 供 join。
     *
     * @param sessionKey 内核排队用的会话键（新聊天尚无 sessionId 时退化为令牌本身）
     */
    fun launch(token: String, sessionKey: String, block: suspend () -> Unit): Job {
        val runId = kernel.submit(
            com.mine.minechat.core.kernel.RunRequest(
                sessionId = sessionKey,
                input = TurnJob(block),
                source = com.mine.minechat.core.kernel.RunSource.USER,
            ),
        )
        runs[token] = runId
        val job = scope.launch {
            try {
                kernel.await(runId)
            } finally {
                writer.remove(token)
                // 令牌（replyId）进程内唯一 ⇒ 只会摘掉自己那条，无须比对身份
                jobs.remove(token)
                runs.remove(token)
            }
            // 插话 = 用户又发了一条消息：本轮已收口 ⇒ 把它作为**新一轮的真实用户消息**发出去
            if (kernel.inboxFor(sessionKey).steers.value.isNotEmpty()) {
                val redirected = kernel.inboxFor(sessionKey).drainStep().joinToString("\n") { it.texts.joinToString("") }
                if (redirected.isNotBlank()) onRedirect(redirected)
            }
        }
        jobs[token] = job
        // Main.immediate：若作业已结束，await 会立即返回 ⇒ 补一次收尾，避免表里残留已完成 Job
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
     *
     * **打断式转向**（用户语义）：若此刻有「待发插话」，停止 = 取消当前这轮 + 立刻用插话开新一轮；
     * 没有插话 = 普通停止。等到内核真的收尾（半截落库跑完）再发，避免与迟到写撞车。
     */
    fun cancelCurrent() {
        val sid = uiState.value.sessionId
        val live = writer.liveFor(sid) ?: return
        val runId = runs[live.replyId]
        val pendingSteers = kernel.inboxFor(sid ?: "").steers.value.isNotEmpty()
        // 先让内核停作业（触发管线内 NonCancellable 半截落库），等待协程随后自然结束
        runId?.let { kernel.cancel(it) }
        jobs[live.replyId]?.cancel()
        if (!pendingSteers || sid == null) return
        scope.launch {
            runId?.let { kernel.await(it) }
            val redirected = kernel.inboxFor(sid).drainStep()
                .joinToString("\n") { it.texts.joinToString("") }
            if (redirected.isNotBlank()) onRedirect(redirected)
        }
    }

    /**
     * 删除会话用：取消该会话**全部**在飞生成并返回 Job 供调用方 join。
     * 必须 join 后再删库——生成管线的取消分支会 `NonCancellable` 落半截内容，
     * 不等它跑完就删行，迟到写会撞 FK（原 bug 的根因之一）。
     */
    fun cancelForSession(sessionId: String): List<Job> {
        val tokens = writer.liveTokensFor(sessionId)
        // 取消内核作业（不 cancel 等待协程——半截落库还在内核协程里跑，cancel 等待会提前 join 返回）
        tokens.forEach { token -> runs[token]?.let { kernel.cancel(it) } }
        return tokens.mapNotNull { token -> jobs[token] }
    }
}