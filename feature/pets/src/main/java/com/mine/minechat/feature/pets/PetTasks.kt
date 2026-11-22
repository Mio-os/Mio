package com.mine.minechat.feature.pets

import com.mine.minechat.core.domain.greeting.GreetingPreview
import com.mine.minechat.core.domain.session.AgentLiveView
import com.mine.minechat.core.domain.session.AgentOutputKind
import com.mine.minechat.core.domain.session.AgentPresentation
import com.mine.minechat.core.domain.session.AgentQueries
import com.mine.minechat.core.domain.session.AgentRunView
import com.mine.minechat.core.domain.session.HistoryRuns
import com.mine.minechat.core.domain.session.NewChat
import com.mine.minechat.core.domain.session.SendChat
import com.mine.minechat.core.domain.session.SessionSendCommands
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.PetBinding
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
        presentation.live(sessionId),
        history.observe(sessionId).mapLatest { runs ->
            val recent = runs.sortedByDescending { it.time }.take(RecentTaskLimit).map { run ->
                val failure = if (run.state == "failed") queries.run(run.id)?.failureCode?.let(::petFailureLabel) else null
                PetTask(run.id, run.state, run.reply?.let { reply(it) }, failure)
            }
            val terminal = runs.filter { it.state != "running" && it.state != "queued" }.map { it.id }.toSet()
            Triple(runs.count { it.state == "queued" }, recent, terminal)
        },
    ) { live, (queued, recent, terminal) ->
        val active = live?.takeUnless { it.runId in terminal }?.toPetActiveTask()
        PetTasksSnapshot(active, queued, recent)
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
    active?.takeIf { it.runId == task.id && task.state == "running" }?.progress?.label ?: petStateLabel(task.state)

internal fun petStateLabel(state: String): String = when (state) {
    "queued" -> "排队中"
    "running" -> "执行中"
    "completed" -> "已完成"
    "failed" -> "失败"
    "cancelled" -> "已取消"
    "interrupted" -> "已中断"
    "skipped" -> "已跳过"
    else -> state
}

private fun petFailureLabel(code: String): String = when (code) {
    "TERMINAL_COMMIT_FAILED", "RECEIPT_NOT_COMMITTED" -> "未能保存任务结果"
    "TURN_FAILED" -> "本轮执行失败"
    else -> code
}

private const val RecentTaskLimit = 3
