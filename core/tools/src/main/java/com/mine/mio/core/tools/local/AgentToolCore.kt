package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.session.SessionTurnService
import com.mine.mio.core.domain.tool.AGENT_TOOL_ID
import com.mine.mio.core.domain.tool.BackgroundResultSink
import com.mine.mio.core.domain.tool.SubagentLiveBus
import com.mine.mio.core.domain.tool.SubagentWorktreePort
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SessionType

// 子代理工具共享层：子代理 = 主库真会话（parentSessionId 标记），生成统一委托 SessionTurnService。
class AgentToolDeps(
    val models: ModelRepository,
    val providers: ProviderRepository,
    val streams: com.mine.mio.core.domain.repository.ChatStreamRepository,
    val selection: ChatSelection,
    val sessions: SessionRepository,
    val assistants: AssistantRepository,
    // 完成事件总线（父会话注入通知）。
    val events: BackgroundResultSink? = null,
    // 子代理工具输出的实时增量总线。
    val live: SubagentLiveBus? = null,
    // 任意会话一轮生成（实现住 feature:chat；生产必填，测试可空）。
    val turns: SessionTurnService? = null,
    // 消息树读口（agent_run fork_parent 的父会话背景快照源；测试可空）。
    val messageRepo: MessageRepository? = null,
    // 真 fork 拷贝口（fork_parent = 父会话窗口按消息树结构拷进子会话；测试可空）。
    val forks: com.mine.mio.core.domain.repository.SessionForkRepository? = null,
    // 可选 Git Worktree 隔离端口（agent_run isolation="worktree" 消费；测试或无 git 环境可空）。
    val worktrees: SubagentWorktreePort? = null,
) {
    // 后台运行器唯一实例（agent_run 的每会话活跃计数）；lazy 破构造环。
    internal val backgroundJobs: AgentBackgroundJobs by lazy { AgentBackgroundJobs(this) }
}

// 真会话存取器：开子（建会话行；任务 user 消息交给 SessionTurnService）。
internal class SubagentRunStore(
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
) {
    // originMessageId = 出生锚（行随消息存亡，锚消息被删即成孤儿清掉；null = 无锚永生）。
    // 建行即快照定型：子代理继承父会话当前生效快照，层级由 sessionType/depth 显式定型。
    suspend fun openChild(
        childId: String,
        parentSessionId: String,
        assistantId: String,
        modelId: String?,
        title: String?,
        task: String,
        originMessageId: String? = null,
        parentConfig: com.mine.mio.core.model.SessionConfig? = null,
    ) {
        val now = System.currentTimeMillis()
        val assistant = assistants.getById(assistantId) ?: error("会话所属助手已不存在。")
        val parent = sessions.getById(parentSessionId) ?: error("父会话已不存在。")
        val childDepth = parent.depth + 1
        if (childDepth > AgentToolCore.MAX_DEPTH) {
            error("子代理深度已达上限（最多 ${AgentToolCore.MAX_DEPTH} 层）。")
        }
        val base = parentConfig ?: AgentConfigResolver.forSession(parent)
        sessions.createSession(
            ChatSession(
                id = childId,
                title = (title ?: task).take(24),
                assistantId = assistantId,
                modelId = modelId,
                createdAt = now,
                updatedAt = now,
                parentSessionId = parentSessionId,
                originMessageId = originMessageId,
                config = base,
                sessionType = SessionType.SUBAGENT,
                depth = childDepth,
            ),
        ) { _ ->
            val effective = AgentConfigResolver.forDelegation(base, modelId)
            effective.copy(
                localTools = if (childDepth < AgentToolCore.MAX_DEPTH) effective.localTools else effective.localTools - AGENT_TOOL_ID,
                workspaceCwd = if (base.workenvId == effective.workenvId) base.workspaceCwd else effective.workspaceCwd,
                workspaceBindingId = if (base.workenvId == effective.workenvId) base.workspaceBindingId else effective.workspaceBindingId,
            )
        }
    }
}

// 子代理工具共享纯函数。
internal object AgentToolCore {

    // 子代理最大层数：主会话 0，最多 3 层子代理（对齐 docs/specs/agent-limits.md）。
    const val MAX_DEPTH = 3

    // 模型可用性（可读错误；null = 可用）。走主聊天同一解析口径。
    suspend fun modelError(models: ModelRepository, providers: ProviderRepository, modelId: String?): String? {
        if (modelId.isNullOrBlank()) return "未绑定聊天模型。"
        val model = models.getById(modelId) ?: return "模型已不存在（id=$modelId）。"
        if (model.type != ModelType.CHAT) return "绑定的模型不是聊天类型。"
        val provider = providers.getById(model.providerId) ?: return "模型所属服务商不存在。"
        if (!provider.enabled) return "服务商已禁用。"
        return null
    }
}