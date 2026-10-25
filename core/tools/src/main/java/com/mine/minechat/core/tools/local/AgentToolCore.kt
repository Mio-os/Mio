package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.session.SessionTurnService
import com.mine.minechat.core.domain.tool.AGENT_TOOL_ID
import com.mine.minechat.core.domain.tool.AgentEventBus
import com.mine.minechat.core.domain.tool.SubagentLiveBus
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.SessionConfig

/**
 * 子代理工具共享层（真会话化 2026-10-22；方案 A 二次修订 2026-10-25）：
 * 子代理 = **主库真会话**（parentSessionId 标记），transcript = 主消息树。
 * 生成不再走独立 `TaskAgentRunner`，统一委托 [SessionTurnService]（主聊天同一条管线）。
 */
class AgentToolDeps(
    val models: ModelRepository,
    val providers: ProviderRepository,
    val streams: com.mine.minechat.core.domain.repository.ChatStreamRepository,
    val selection: ChatSelection,
    val sessions: SessionRepository,
    val assistants: AssistantRepository,
    /** 真会话 transcript 读口（续聊前置校验；写入由 SessionTurnService 统一负责）。 */
    val messages: MessageRepository,
    /** 完成事件总线（父会话注入通知）。 */
    val events: AgentEventBus? = null,
    /** 实时增量总线（页面流式 + runningIds）。 */
    val live: SubagentLiveBus? = null,
    /** 任意会话一轮生成（实现住 feature:chat；生产必填，测试可空）。 */
    val turns: SessionTurnService? = null,
) {
    /**
     * 后台运行器**唯一实例**：agent_run / agent_send 共享同一份活跃计数，
     * 各建各的会把每会话上限闸拆散。lazy 破构造环。
     */
    internal val backgroundJobs: AgentBackgroundJobs by lazy { AgentBackgroundJobs(this) }
}

/** 真会话存取器：开子（建会话行；任务 user 消息交给 SessionTurnService）。 */
internal class SubagentRunStore(
    private val sessions: SessionRepository,
    private val assistants: AssistantRepository,
) {
    /**
     * [originMessageId] = 出生锚（行随消息存亡）：派发本子会话的那条助手消息 id。
     * 锚指向的消息被删 ⇒ 本行成孤儿 ⇒ 由扫除口清掉；null = 无锚永生（仅非生成直调面可达）。
     *
     * **建行即快照定型**（#47 D1；方案 A 修订）：子代理继承**父会话当前生效快照**
     * （会话级覆盖也随之继承），不再回读助手出厂值；快照里扣掉 agent 组 = 第一刀不递归派发。
     */
    suspend fun openChild(
        childId: String,
        parentSessionId: String,
        assistantId: String,
        modelId: String?,
        description: String?,
        task: String,
        originMessageId: String? = null,
    ) {
        val now = System.currentTimeMillis()
        val assistant = assistants.getById(assistantId) ?: error("会话所属助手已不存在。")
        val base = sessions.getById(parentSessionId)?.config ?: SessionConfig.of(assistant)
        val config = base.copy(localTools = base.localTools.filter { it != AGENT_TOOL_ID })
        sessions.upsert(
            ChatSession(
                id = childId,
                title = (description ?: task).take(24),
                assistantId = assistantId,
                modelId = modelId,
                createdAt = now,
                updatedAt = now,
                parentSessionId = parentSessionId,
                originMessageId = originMessageId,
                config = config,
            ),
        )
    }
}

/** 子代理工具共享纯函数。 */
internal object AgentToolCore {

    /** 模型可用性（可读错误；null = 可用）。走主聊天同一解析口径，不再限制 OpenAI / TOOL。 */
    suspend fun modelError(models: ModelRepository, providers: ProviderRepository, modelId: String?): String? {
        if (modelId.isNullOrBlank()) return "未绑定聊天模型。"
        val model = models.getById(modelId) ?: return "模型已不存在（id=$modelId）。"
        if (model.type != ModelType.CHAT) return "绑定的模型不是聊天类型。"
        val provider = providers.getById(model.providerId) ?: return "模型所属服务商不存在。"
        if (!provider.enabled) return "服务商已禁用。"
        return null
    }
}