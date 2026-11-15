package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.SessionForkRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionTurnRequest
import com.mine.minechat.core.domain.session.SessionTurnResult
import com.mine.minechat.core.domain.session.SessionTurnService
import com.mine.minechat.core.domain.tool.SCHEDULE_TOOL_ID
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.SessionType
import com.mine.minechat.core.model.SYSTEM_ASSISTANT_ID
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred

// 子代理执行体（2026-11-09 v2，取代旧 Isolated 轨的 TaskAgentRunner 私有回环——派发统一四律
// 对 AUTO 任务同样适用）：一次 run = 建 AUTO 子会话 → 任务提示词代发为第一条消息 → SessionTurnService
// 主管线一轮。预设/世界书/正则/工具组全走 SessionConfig（三件套覆盖）；过程落普通消息树可回看可续话。
// CHILD × 指定会话 = 全量 fork（copy 整个主会话）；ASSISTANT/GLOBAL = 全新子会话（无 fork）。
// ⚠ turns 必须 Lazy：SessionTurnService → HeadlessTurnRunner → ChatGenerationHost →（构造期）
// ToolCatalog → AgentRunTool(turns) 是真实构造环，eager 解析冷启动 StackOverflow（同 MemoryModule 纪律）。
class AutomationChildEngine(
    private val sessionRepo: SessionRepository,
    private val assistantRepo: AssistantRepository,
    private val forkRepo: SessionForkRepository,
    private val turns: Lazy<SessionTurnService>,
) {

    // 一次子代理 run 的结果（编排器记 run 用）
    data class ChildResult(
        val sessionId: String,
        val status: SessionTurnResult.Status,
        val error: String?,
        val durationMs: Long,
        val parts: List<ChatMessagePart> = emptyList(),
    )

    // payloadSessionId = Rounds 命中的会话（有值时优先于任务锚——「攒够 N 轮的那个会话」）
    suspend fun run(
        task: AutomationTask,
        payloadSessionId: String?,
        branch: List<String>? = null,
        input: List<ChatMessagePart> = emptyList(),
    ): ChildResult {
        val started = System.currentTimeMillis()

        // 1. 锚解析：payload（Rounds 命中会话）> SESSION 锚 > ASSISTANT / GLOBAL（无源会话，全新子会话）
        val sourceId = payloadSessionId?.takeIf { it.isNotBlank() }
            ?: task.anchorId.takeIf { task.anchorType == "SESSION" }
        val source = sourceId?.let { sessionRepo.getById(it) }
        val assistantId = source?.assistantId
            ?: task.anchorId.takeIf { task.anchorType == "ASSISTANT" }
            ?: SYSTEM_ASSISTANT_ID
        val assistant = assistantRepo.getById(assistantId)

        // 2. 基础配置（源会话快照 ?: 助手配置 ?: 空）+ 三件套覆盖；防递归：任务执行轮剔定时唤醒组
        val base = source?.config ?: assistant?.let { assistantRepo.assistantConfig(it.id) } ?: SessionConfig()
        val config = base.copy(
            presetId = task.presetId.ifBlank { base.presetId },
            localTools = task.toolGroups - SCHEDULE_TOOL_ID,
        )
        // 模型解析链：任务三件套 > 源会话模型 > 助手默认
        val modelId = task.modelId.ifBlank { source?.modelId ?: "" }.ifBlank { assistant?.modelId ?: "" }

        // 3. AUTO 子会话（有源会话 = 直接子级；无源 = 全局子级挂 builtin_system）
        val childId = UUID.randomUUID().toString()
        sessionRepo.upsert(
            ChatSession(
                id = childId,
                title = task.title,
                assistantId = assistantId,
                modelId = modelId.takeIf { it.isNotBlank() },
                parentSessionId = source?.id,
                sessionType = SessionType.AUTO,
                depth = if (source == null) 0 else 1,
                config = config,
            ),
        )

        // 4. CHILD × 指定会话：全量 fork（copy 整个主会话——全部版本组/摘要行/压缩前历史）
        if (source != null) {
            if (branch == null) forkRepo.forkFull(source.id, childId)
            else if (branch.isNotEmpty()) forkRepo.forkWindow(source.id, childId, branch)
        }

        // 5. 主管线一轮：任务提示词 = 派发器代发的第一条消息
        val done = CompletableDeferred<SessionTurnResult>()
        val accepted = turns.value.start(
            SessionTurnRequest(
                sessionId = childId,
                input = input.ifEmpty { listOf(ChatMessagePart.Text("自动化任务已触发。")) },
                modelId = modelId.takeIf { it.isNotBlank() },
                onFinished = { result -> done.complete(result) },
            ),
        )
        if (!accepted) {
            return ChildResult(
                sessionId = childId,
                status = SessionTurnResult.Status.FAILED,
                error = "生成服务未装配或子会话已在运行。",
                durationMs = System.currentTimeMillis() - started,
            )
        }
        val result = try {
            done.await()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            turns.value.cancel(childId)
            throw cancelled
        }
        return ChildResult(
            sessionId = childId,
            status = result.status,
            error = result.error,
            parts = result.parts,
            durationMs = System.currentTimeMillis() - started,
        )
    }
}
