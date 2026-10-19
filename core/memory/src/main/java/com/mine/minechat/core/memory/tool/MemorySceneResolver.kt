package com.mine.minechat.core.memory.tool

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.MessageRepository

/**
 * 现场卡的会话语境解析（方案 §3.5 作用域解析）：主对话 = ChatSelection 动态绑定（当前选中会话）；
 * 做梦整理 = 构造时显式钉死（后台跑 X 会话不串当前会话，对齐 workenv 按 env 绑定）。
 * M2 起 [assistantId] 同时供文件域分流（scope="assistant" → 该助手域）。
 */
internal interface SceneResolver {
    suspend fun sessionId(): String?

    /** 当前助手 id（文件域 assistant scope 的目标；null = 本任务无助手语境）。 */
    suspend fun assistantId(): String?

    /** 该会话当前链祖先集（选卡用）。 */
    suspend fun ancestorsOf(sessionId: String): Set<String>

    /** 该会话当前链尾消息 id（写卡锚）。 */
    suspend fun anchorOf(sessionId: String): String?
}

/** 主对话绑定：当前选中会话 + 当前助手 + 时间线动态读取。 */
internal class SelectionSceneResolver(
    private val selection: ChatSelection,
    private val messageRepo: MessageRepository,
) : SceneResolver {
    override suspend fun sessionId(): String? = selection.selectedSessionId.value

    override suspend fun assistantId(): String? =
        selection.currentAssistantId.value.ifBlank { null }

    override suspend fun ancestorsOf(sessionId: String): Set<String> = runCatching {
        messageRepo.getTimeline(sessionId).messages.map { it.id }.toSet()
    }.getOrDefault(emptySet())

    override suspend fun anchorOf(sessionId: String): String? = runCatching {
        messageRepo.getTimeline(sessionId).messages.lastOrNull()?.id
    }.getOrNull()
}

/** 做梦整理绑定（SESSION 域）：钉死单个会话，时间线首读缓存（回环内不再抖）。 */
internal class PinnedSceneResolver(
    private val pinnedSessionId: String,
    private val messageRepo: MessageRepository,
) : SceneResolver {
    private var timelineIds: List<String>? = null

    private suspend fun ids(): List<String> =
        timelineIds ?: runCatching { messageRepo.getTimeline(pinnedSessionId).messages.map { it.id } }
            .getOrDefault(emptyList())
            .also { timelineIds = it }

    override suspend fun sessionId(): String = pinnedSessionId

    override suspend fun assistantId(): String? = null

    override suspend fun ancestorsOf(sessionId: String): Set<String> =
        if (sessionId == pinnedSessionId) ids().toSet() else emptySet()

    override suspend fun anchorOf(sessionId: String): String? =
        if (sessionId == pinnedSessionId) ids().lastOrNull() else null
}

/** 做梦整理绑定（ASSISTANT 域，M2）：钉死单个助手；会话语境一律空（scene 伪路径被拒）。 */
internal class PinnedAssistantResolver(
    private val pinnedAssistantId: String,
) : SceneResolver {
    override suspend fun sessionId(): String? = null
    override suspend fun assistantId(): String = pinnedAssistantId
    override suspend fun ancestorsOf(sessionId: String): Set<String> = emptySet()
    override suspend fun anchorOf(sessionId: String): String? = null
}

/** GLOBAL 整理绑定：现场卡与助手域都禁用（模型误用 scene / assistant scope 得可读拒绝，不崩溃）。 */
internal object NoSceneResolver : SceneResolver {
    override suspend fun sessionId(): String? = null
    override suspend fun assistantId(): String? = null
    override suspend fun ancestorsOf(sessionId: String): Set<String> = emptySet()
    override suspend fun anchorOf(sessionId: String): String? = null
}
