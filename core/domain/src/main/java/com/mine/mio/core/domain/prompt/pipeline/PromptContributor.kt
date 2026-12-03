package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.workspace.WorkspaceRun
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.SessionConfig

// 提示词片段挂载位置：
// STATIC_PREFIX 置入系统前缀区并参与单回合 KV 静态前缀指纹锁定；
// DYNAMIC_TAIL 置入消息尾部，承载当轮检索或动态上下文。
enum class PromptSlot {
    STATIC_PREFIX,
    DYNAMIC_TAIL,
}

// 一条声明式提示词片段（由显式挂接的扩展或插件产出）。
data class PromptSection(
    val key: String,
    val content: String,
    val slot: PromptSlot = PromptSlot.STATIC_PREFIX,
    val role: String = "system",
)

// 提示词与宏提供者统一只读上下文快照（供内置 MacroProvider 与外部 PromptContributor/插件同权消费）。
data class PromptContributionContext(
    val sessionId: String?,
    val assistant: Assistant,
    val config: SessionConfig,
    val modelWireId: String,
    val history: List<ChatMessage>,
    val userInputText: String,
    val toolNames: Set<String>,
    val systemPromptOverride: String,
    val workspace: WorkspaceRun? = null,
)

// 开放提示词扩展点（挂入 TurnPipelineRegistry，支持 Global / Assistant / Session / Run / OptIn 五级作用域）：
// 1. contribute(...) 产出一组静态前缀或动态尾部提示词段（供显式启用的外部扩展/插件使用；内置能力统一走可见预设宏，不做暗箱隐式注入）；
// 2. transformMessages(...) 对组装出的 PromptMessage 做结构净化（如回收旧轮项目 Skill 正文）；
// 3. prefixRevision(...) 提供静态前缀缓存指纹。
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

// 通用提示词贡献管线执行器：把已注册的 PromptContributor 按 STATIC_PREFIX / DYNAMIC_TAIL 拼入消息序列并执行 transformMessages。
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
}
