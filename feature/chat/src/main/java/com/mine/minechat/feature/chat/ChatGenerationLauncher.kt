package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.TurnJob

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
    /** 待送达输送口：本轮完整收口后把队首那条作为**新用户消息**发出（宿主注入 → 正常发送链路）。 */
    private val onRedirect: suspend (sessionId: String, pendingId: String, parts: List<com.mine.minechat.core.model.ChatMessagePart>) -> Unit = { _, _, _ -> },
    /** 执行权归属（T1.4a）：一轮生成的 job 由内核持有，本类只做等待与终态清理。 */
    private val kernel: com.mine.minechat.core.kernel.AgentKernel<TurnJob> = turnJobKernel(scope),
    /** P5：收口后 goal 续跑检查（宿主注入；null = 不检查）。 */
    private val onGoalCheck: ((String) -> Unit)? = null,
) {

    /** 生成 Job 表（键 = 令牌）：**支持跨会话并发**（对齐 MR，多个会话可同时生成）；「停止」只取消当前显示会话那条。 */
    private val jobs = mutableMapOf<String, Job>()
    /** 令牌 → 内核 runId（取消要走内核，不能只 cancel 等待协程）。 */
    private val runs = mutableMapOf<String, com.mine.minechat.core.kernel.RunId>()

    /**
     * 启动一次会话内生成：**交给内核排队与调度**，本地只保留一个「等待终局」的 Job 供 join。
     *
     * @param sessionKey 内核排队用的会话键（新聊天尚无 sessionId 时退化为令牌本身）
     * @param steerSession 本轮**真实会话 id** 的取值口：收尾时用它 drain 插话队列。
     *   ⚠ 不能收尾时读 `writer.live(token)`——落库路径 `persist` 的第③步就是摘在飞态，
     *   收尾时它**必然已为 null**（2026-11-02 真机「插话被吞、第二轮不起」的根因）。
     *   新聊天首发场景发起时还没有会话 id，故用取值口延迟到收尾再读。
     */
    fun launch(
        token: String,
        sessionKey: String,
        steerSession: () -> String? = { null },
        /** 唤醒源（T1.6）：UI 发送 = USER，定时 / 作业 / 子代理各归其位。 */
        source: com.mine.minechat.core.kernel.RunSource = com.mine.minechat.core.kernel.RunSource.USER,
        block: suspend (com.mine.minechat.core.agent.AgentLoopListener) -> Unit,
    ): Job {
        val runId = kernel.submit(
            com.mine.minechat.core.kernel.RunRequest(
                sessionId = sessionKey,
                input = TurnJob(block),
                source = source,
            ),
        )
        runs[token] = runId
        val job = scope.launch {
            try {
                kernel.await(runId)
            } finally {
                // 会话 id 必须在摘在飞态**之后**也能拿到 ⇒ 走调用方取值口（不是 writer.live）
                val clearSession = steerSession() ?: sessionKey.takeIf { it != token }
                writer.remove(token)
                // 令牌（replyId）进程内唯一 ⇒ 只会摘掉自己那条，无须比对身份
                jobs.remove(token)
                runs.remove(token)
                if (clearSession != null) {
                    launchPendingDelivery(runId, clearSession)
                    // P5：收口后 goal 续跑检查
                    onGoalCheck?.invoke(clearSession)
                }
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
     * **待送达输送**（next-turn 语义，用户拍板 2026-11-02）：等内核**真正收尾**后，从会话队列取**一条**
     * （插话与排队同一条队列、按入队顺序），交宿主按「新用户消息」发出（＝消息 2 新开一轮）。
     * 下一条由那一轮收口后的同一个口子再取——天然串行、顺序不丢。
     *
     * 为什么另起协程再 await：本 Job 可能被 [cancelCurrent] 取消——在它的 finally 里直接送，会赶在
     * 取消收尾的 NonCancellable 半截落库之前，紧接的新一轮锚会落到旧链上。等内核真正结束才是安全点。
     * 送达异常静默（不让收尾协程炸掉）；队列已被取走，该条不再重试——失败路径按「丢一条待发」处理。
     */
    private fun launchPendingDelivery(runId: com.mine.minechat.core.kernel.RunId?, sessionId: String) {
        scope.launch {
            runId?.let { runCatching { kernel.await(it) } }
            val next = kernel.inboxFor(sessionId).takeNext() ?: return@launch
            val parts = next.message.texts.map { com.mine.minechat.core.model.ChatMessagePart.Text(it) } +
                next.message.images.map { com.mine.minechat.core.model.ChatMessagePart.Image(it.url) }
            runCatching { onRedirect(sessionId, next.id, parts) }
        }
    }

    /**
     * 停止生成：只取消**当前显示会话**那条（其他会话的生成不受影响）。
     *
     * **打断式转向**（用户语义）：停止 = 取消当前轮；若此刻队列有「待发消息」，本轮真正收尾后由
     * [launchPendingDelivery] 把队首那条作为新用户消息发出（无需在这里另起一条路径，避免双份送达）。
     */
    fun cancelCurrent() {
        val sid = uiState.value.sessionId
        val live = writer.liveFor(sid) ?: return
        val runId = runs[live.replyId]
        // 先让内核停作业（触发管线内 NonCancellable 半截落库），等待协程随后自然结束
        runId?.let { kernel.cancel(it) }
        jobs[live.replyId]?.cancel()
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