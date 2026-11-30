package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.workspace.WorkspacePrompt
import com.mine.mio.core.domain.workspace.WorkspaceRun
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.SessionConfig

// 提示词片段挂载位置：
// STATIC_PREFIX 置入系统前缀区并参与单回合 KV 静态前缀指纹锁定（不击穿缓存）；
// DYNAMIC_TAIL 置入消息尾部，承载当轮检索或动态上下文。
enum class PromptSlot {
    STATIC_PREFIX,
    DYNAMIC_TAIL,
}

// 一条声明式提示词片段（由内置能力或外部插件产出）。
data class PromptSection(
    val key: String,
    val content: String,
    val slot: PromptSlot = PromptSlot.STATIC_PREFIX,
    val role: String = "system",
)

// 提示词贡献者上下文（只读快照，供内置贡献者与外部扩展同权消费）。
data class PromptContributionContext(
    val sessionId: String?,
    val assistant: Assistant,
    val config: SessionConfig,
    val modelWireId: String,
    val history: List<ChatMessage>,
    val userInputText: String,
    val toolNames: Set<String>,
    val systemPromptOverride: String,
    val usingPreset: Boolean,
    val workspace: WorkspaceRun? = null,
    val hasExplicitWorkspaceEnvMacro: Boolean = false,
    val deferredEnvironmentPlaceholder: String = "",
)

// 开放提示词扩展点（挂入 TurnPipelineRegistry，支持 Global / Assistant / Session / Run 四级作用域与热卸载）：
// 1. contribute(...) 产出一组静态前缀或动态尾部提示词段；
// 2. transformMessages(...) 对最终组装出的 PromptMessage 表做轻量净化/改写；
// 3. prefixRevision(...) 提供静态前缀缓存指纹（返回 null 表示不改变单回合静态前缀指纹）。
interface PromptContributor {
    val id: String
    val priority: Int get() = 100

    fun appliesTo(context: PromptContributionContext): Boolean = true

    suspend fun contribute(context: PromptContributionContext): List<PromptSection> = emptyList()

    suspend fun transformMessages(
        context: PromptContributionContext,
        messages: List<PromptMessage>,
    ): List<PromptMessage> = messages

    suspend fun prefixRevision(
        sessionId: String?,
        assistant: Assistant,
        config: SessionConfig,
        modelWireId: String,
    ): Any? = null
}

// 通用提示词贡献管线执行器：把所有注册的 PromptContributor 按 STATIC_PREFIX / DYNAMIC_TAIL
// 拼入目标消息序列并执行 transformMessages；纯 Agent 无预设拼装也在此收口。
internal object PromptContributionRunner {

    suspend fun apply(
        base: List<PromptMessage>,
        context: PromptContributionContext,
        contributors: List<PromptContributor>,
    ): List<PromptMessage> {
        if (contributors.isEmpty()) return base
        val staticSections = mutableListOf<PromptSection>()
        val dynamicSections = mutableListOf<PromptSection>()
        for (contributor in contributors) {
            if (!contributor.appliesTo(context)) continue
            for (section in contributor.contribute(context)) {
                if (section.content.isBlank()) continue
                when (section.slot) {
                    PromptSlot.STATIC_PREFIX -> staticSections += section
                    PromptSlot.DYNAMIC_TAIL -> dynamicSections += section
                }
            }
        }
        var current = base
        if (staticSections.isNotEmpty()) {
            val insertAt = current.indexOfFirst { it.role != "system" }.let { if (it < 0) current.size else it }
            val prefixMsgs = staticSections.map { PromptMessage(role = it.role, texts = listOf(it.content)) }
            current = current.subList(0, insertAt) + prefixMsgs + current.subList(insertAt, current.size)
        }
        if (dynamicSections.isNotEmpty()) {
            current = current + dynamicSections.map { PromptMessage(role = it.role, texts = listOf(it.content)) }
        }
        for (contributor in contributors) {
            if (!contributor.appliesTo(context)) continue
            current = contributor.transformMessages(context, current)
        }
        return current
    }

    suspend fun assemblePresetless(
        assistant: Assistant,
        cfg: SessionConfig,
        hist: List<PipelineHistoryMessage>,
        knowledgeQuery: String,
        beforeRunKnowledge: (suspend (knowledgeBaseId: String, input: String) -> String)?,
        context: PromptContributionContext,
        contributors: List<PromptContributor>,
        workspacePrompt: WorkspacePrompt? = null,
        deferWorkspace: Boolean = false,
    ): AssembledPrompt {
        val base = mutableListOf<PromptMessage>()
        val leadingSystem = context.systemPromptOverride.trim()
            .ifBlank { assistant.description.trim() }
        if (leadingSystem.isNotEmpty()) {
            base += PromptMessage(role = "system", texts = listOf(leadingSystem))
        }
        val historyMessages = ChatInputMapper.toPromptMessages(
            hist.map {
                PipelineMessage(
                    role = it.role,
                    content = it.content,
                    slot = "chatHistory",
                    segments = it.segments,
                    reasoning = it.reasoning,
                    thinkingSignatures = it.thinkingSignatures,
                    images = it.images,
                    videos = it.videos,
                )
            },
        )
        base += historyMessages
        if (beforeRunKnowledge != null && cfg.knowledgeBaseId.isNotBlank() && knowledgeQuery.isNotBlank()) {
            val recalled = beforeRunKnowledge(cfg.knowledgeBaseId, knowledgeQuery).trim()
            if (recalled.isNotEmpty()) {
                base += PromptMessage(role = "system", texts = listOf(recalled))
            }
        }
        val applied = apply(base, context, contributors)
        return AssembledPrompt(
            messages = if (deferWorkspace) applied else workspacePrompt?.render(applied, context.toolNames) ?: applied,
            workspacePrompt = workspacePrompt.takeIf { deferWorkspace },
        )
    }
}
