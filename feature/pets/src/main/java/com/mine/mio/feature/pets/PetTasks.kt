package com.mine.mio.feature.pets

import com.mine.mio.core.domain.greeting.GreetingPreview
import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.domain.session.AgentOutputKind
import com.mine.mio.core.domain.session.AgentPresentation
import com.mine.mio.core.domain.session.AgentQueries
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.HistoryRuns
import com.mine.mio.core.domain.session.NewChat
import com.mine.mio.core.domain.session.SendChat
import com.mine.mio.core.domain.session.SessionSendCommands
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.PetBinding
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import java.util.UUID

internal data class PetTask(
    val id: String,
    val state: String,
    val reply: PetReply?,
    val failure: String? = null,
)

internal data class PetReply(val id: String, val text: String)

internal enum class PetProgress(val label: String) {
    Request("请求中"), Thinking("思考中"), Calling("调用中"), Replying("回复中"), Confirmation("待确认")
}

internal data class PetActiveTask(val runId: String?, val progress: PetProgress)

internal data class PetTasksSnapshot(
    val active: PetActiveTask? = null,
    val queued: Int = 0,
    val recent: List<PetTask> = emptyList(),
)

internal class PetTasks(
    private val sends: SessionSendCommands,
    private val presentation: AgentPresentation,
    private val history: HistoryRuns,
    private val queries: AgentQueries,
    private val readMessage: suspend (String) -> ChatMessage?,
    private val resolveGreetings: suspend (Assistant) -> List<String>,
) {
    suspend fun send(binding: PetBinding, assistant: Assistant, text: String) = sends.send(
        SendChat(
            sessionId = binding.sessionId,
            newChat = NewChat(assistant.id),
            parts = listOf(ChatMessagePart.Text(text)),
            requestId = UUID.randomUUID().toString(),
            greeting = if (binding.sessionId == null) GreetingPreview(resolveGreetings(assistant)) else null,
        ),
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(sessionId: String) = combine(
        presentation.live(sessionId).catch { e ->
            MineLog.w("Pets", "无法订阅会话实时流: sessionId=$sessionId", e)
            emit(null)
        },
        history.observe(sessionId)
            .catch { e ->
                MineLog.w("Pets", "无法订阅会话历史运行流: sessionId=$sessionId", e)
                emit(emptyList())
            }
            .mapLatest { runs ->
                val recent = runs.sortedByDescending { it.time }.take(RecentTaskLimit).map { run ->
                    val failure = if (run.state.trim().equals("failed", ignoreCase = true)) {
                        try {
                            queries.run(run.id)?.failureCode?.let(::petFailureLabel)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            MineLog.w("Pets", "读取失败任务详情异常: runId=${run.id}", e)
                            null
                        }
                    } else {
                        null
                    }
                    val taskReply = run.reply?.let { replyId ->
                        try {
                            reply(replyId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            MineLog.w("Pets", "读取任务回复消息异常: replyId=$replyId", e)
                            null
                        }
                    }
                    PetTask(run.id, run.state, taskReply, failure)
                }
                val terminal = runs.filter {
                    val s = it.state.trim().lowercase()
                    s != "running" && s != "queued"
                }.map { it.id }.toSet()
                Triple(runs.count { it.state.trim().equals("queued", ignoreCase = true) }, recent, terminal)
            },
    ) { live, (queued, recent, terminal) ->
        val active = live?.takeUnless { it.runId in terminal }?.toPetActiveTask()
        PetTasksSnapshot(active, queued, recent)
    }.catch { e ->
        MineLog.w("Pets", "桌宠任务快照流异常: sessionId=$sessionId", e)
        emit(PetTasksSnapshot())
    }

    suspend fun await(runId: String): AgentRunView? = queries.awaitRun(runId)

    suspend fun reply(id: String): PetReply? {
        val message = readMessage(id)?.takeIf { it.role == ChatRole.Assistant } ?: return null
        val text = message.parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }
        return if (text.isBlank()) null else PetReply(message.id, text)
    }
}

internal fun AgentLiveView.toPetActiveTask(): PetActiveTask? {
    val progress = when (phase) {
        AgentLiveView.Phase.COMPLETED, AgentLiveView.Phase.FAILED -> return null
        AgentLiveView.Phase.TOOL_EXECUTING -> PetProgress.Calling
        AgentLiveView.Phase.STREAMING -> when (output) {
            AgentOutputKind.THINKING -> PetProgress.Thinking
            AgentOutputKind.TOOL -> PetProgress.Calling
            AgentOutputKind.REPLY -> PetProgress.Replying
            null -> PetProgress.Request
        }
        else -> PetProgress.Request
    }
    return PetActiveTask(runId, if (awaitingConfirmation) PetProgress.Confirmation else progress)
}

internal fun PetTasksSnapshot.labelFor(task: PetTask): String =
    active?.takeIf { it.runId == task.id && task.state.trim().equals("running", ignoreCase = true) }?.progress?.label
        ?: petStateLabel(task.state)

internal fun petStateLabel(state: String): String = when (state.trim().lowercase()) {
    "queued" -> "排队中"
    "running" -> "执行中"
    "completed" -> "已完成"
    "failed" -> "失败"
    "cancelled", "canceled" -> "已取消"
    "interrupted" -> "已中断"
    "skipped" -> "已跳过"
    else -> state
}

internal fun petFailureLabel(code: String): String = when (code.trim().lowercase()) {
    "terminal_commit_failed", "receipt_not_committed" -> "未能保存任务结果"
    "turn_failed" -> "本轮执行失败"
    "doom_loop_tripped" -> "检测到重复失败循环，已安全熔断"
    else -> code
}

private const val RecentTaskLimit = 3
