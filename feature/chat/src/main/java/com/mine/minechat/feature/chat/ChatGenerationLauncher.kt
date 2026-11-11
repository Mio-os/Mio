package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.kernel.RunId

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

// 生成协程的登记 / 终态清理 / 错误投递：「在飞生成」的生命周期半段（令牌 → Job → 终局），
// 内容半段在 ChatTimelineWriter；launch 收请求构建器（返回 TurnRequest，null = 不提交），执行交内核。
internal class ChatGenerationLauncher(
    private val scope: CoroutineScope,
    private val writer: ChatTimelineWriter,
    private val uiState: MutableStateFlow<ChatUiState>,
    // 生成失败且用户看不见该会话时的投递口（宿主注入：失败通知）。
    private val onFailure: (sessionId: String, text: String) -> Unit,
    // 待送达输送口：本轮完整收口后把队首那条作为新用户消息发出（宿主注入 → 正常发送链路）。
    private val onRedirect: suspend (sessionId: String, pendingId: String, parts: List<com.mine.minechat.core.model.ChatMessagePart>) -> Unit = { _, _, _ -> },
    // 执行权归属：一轮生成的 job 由内核持有，本类只做等待与终态清理。
    private val kernel: com.mine.minechat.core.kernel.AgentKernel = com.mine.minechat.core.kernel.AgentKernel(scope),
    // 收口后 goal 续跑检查（宿主注入；null = 不检查）。
    private val onGoalCheck: ((String) -> Unit)? = null,
) {

    // 生成 Job 表（键 = 令牌）：支持跨会话并发；「停止」只取消当前显示会话那条。
    private val jobs = mutableMapOf<String, Job>()
    // 令牌 → 内核 runId（取消要走内核，不能只 cancel 等待协程）。
    private val runs = mutableMapOf<String, RunId>()

    // 启动一次会话内生成：跑请求构建器（提交前准备）→ 交给内核排队与调度；本地只留「等待终局」的 Job 供 join。
    // request 返回 null = 中途失效不提交；构建器抛异常（非取消）= 提交前失败 → 摘在飞态 + 失败回音。
    // steerSession：本轮真实会话 id 的取值口（收尾时 drain 插话队列；不能读 writer.live——那时在飞态已摘）。
    fun launch(
        token: String,
        sessionKey: String,
        steerSession: () -> String? = { null },
        request: suspend () -> TurnRequest?,
    ): Job {
        val job = scope.launch {
            var runId: RunId? = null
            try {
                val req = request() ?: return@launch
                runId = kernel.submit(req)
                runs[token] = runId
                kernel.await(runId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 提交前失败：在飞态摘除在 finally、失败回音在此
                onFailure(sessionKey, generationErrorText(e))
            } finally {
                // 会话 id 必须在摘在飞态之后也能拿到 ⇒ 走调用方取值口（不是 writer.live）
                val clearSession = steerSession() ?: sessionKey.takeIf { it != token }
                writer.remove(token)
                // 令牌（replyId）进程内唯一 ⇒ 只会摘掉自己那条，无须比对身份
                jobs.remove(token)
                runs.remove(token)
                if (clearSession != null) {
                    launchPendingDelivery(runId, clearSession)
                    // 收口后 goal 续跑检查
                    onGoalCheck?.invoke(clearSession)
                }
            }
        }
        jobs[token] = job
        // Main.immediate：若作业已结束（构建器同步返回 null），补一次收尾，避免表里残留已完成 Job
        if (job.isCompleted) jobs.remove(token)
        return job
    }

    // 待送达输送：等内核真正收尾后领取待发输入（先取全部立即插话、再多取一条排队），交宿主按新用户消息发出。
    // 另起协程再 await：本 Job 可能被 cancelCurrent 取消，等内核真正结束才是安全点。
    private fun launchPendingDelivery(runId: RunId?, sessionId: String) {
        scope.launch {
            runId?.let { runCatching { kernel.await(it) } }
            // 一次只送一条（立即档优先），天然串行、顺序不丢；下一条由下一轮收口后再取。
            val next = kernel.inboxFor(sessionId).takeNext() ?: return@launch
            // 原始 parts 优先（Document 卡保真）；缺失才由 PromptMessage 重建
            val parts = next.parts ?: next.message.texts.map { com.mine.minechat.core.model.ChatMessagePart.Text(it) } +
                next.message.images.map { com.mine.minechat.core.model.ChatMessagePart.Image(it.url) }
            // 送达失败（DB/异常）不吞：重新回队等下一轮收口再送，绝不静默丢
            runCatching { onRedirect(sessionId, next.id, parts) }
                .onFailure { kernel.inboxFor(sessionId).offerTurn(next.message, next.preview, next.parts) }
        }
    }

    // 停止生成：只取消当前显示会话那条；队列有待发消息时由 launchPendingDelivery 送达。
    fun cancelCurrent() {
        val sid = uiState.value.sessionId
        val live = writer.liveFor(sid)
        // 内核作业按会话取消（2026-11-11 修「插话后按停止零反应」）：插话段切换后在飞气泡换新 replyId，
        // runs/jobs 只登记原 token，按它查必落空；会话键在插话段切换/程序化轮下都稳定。
        if (sid != null) kernel.cancelSession(sid)
        if (live == null) return
        // 提交前窗口（内核尚无 run，cancelSession 够不着）：掐请求构建协程；此刻必无插话，live 键 = 原 token。
        val token = live.replyId
        runs[token]?.let { kernel.cancel(it) }
        jobs[token]?.cancel()
    }

    // 删除会话用：取消该会话全部在飞生成并返回 Job 供调用方 join（必须 join 后再删库，否则迟到写会撞 FK）。
    fun cancelForSession(sessionId: String): List<Job> {
        val tokens = writer.liveTokensFor(sessionId)
        // 取消内核作业（不 cancel 等待协程——半截落库还在内核协程里跑）
        tokens.forEach { token -> runs[token]?.let { kernel.cancel(it) } }
        return tokens.mapNotNull { token -> jobs[token] }
    }
}
