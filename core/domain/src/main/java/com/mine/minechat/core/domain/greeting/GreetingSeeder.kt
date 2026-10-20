package com.mine.minechat.core.domain.greeting

import com.mine.minechat.core.domain.prompt.card.AssistantCardMapper
import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 开场白播种域用例（懒播种两段式的域规则半段，自 feature:chat ChatGreetingSeeder 下沉，2026-10-20）：
 *
 *  - **候选裁决**（[resolveGreetings]）：主开场白空 → **整组不播**（备用非空也不播，对齐 MR）；
 *    逐条独立宏解析（对齐 MR 逐条 resolve，条内 setvar 不跨条污染；上下文对齐 PromptBuilder
 *    第 3 步——{{user}}/{{persona}} ← 用户档案，映射唯一出处 = [AssistantCardMapper.macroContextOf]；
 *    纯 CPU 活在 [Dispatchers.Default]）。档案只在候选非空后才取（无开场白助手零 DataStore 读）。
 *  - **首发落库**（[persistPending]）：懒播种的「懒」——只有真实会话（用户发言）才写库：
 *    守卫 [MessageRepository.hasAnyMessage]（铁律「只影响新建会话」，旧会话一行不写）先行，
 *    错配（待发态是别的助手的）按目标助手**现场重解析**，整组经 [MessageRepository.seedGreeting]
 *    写成会话根部真实版本组，返回当前选中版本行 id（= 用户消息的 parentId；ChatGPT 式分叉树：
 *    切换开场白版本 = 切换其下整棵子树）。
 *
 * 竞态编排（代际令牌 / 在飞去重）、UI 投影（虚拟气泡）与预热时序留 feature:chat ChatGreetingSeeder。
 */
class GreetingSeeder(
    private val settingsRepo: SettingsRepository,
    private val messageRepo: MessageRepository,
) {

    /** 原始候选：主开场白 + 备用（对齐 MR：主空 → 整组不播，即使备用非空）。 */
    fun rawGreetings(assistant: Assistant?): List<String> {
        val main = assistant?.firstMessage.orEmpty()
        if (assistant == null || main.isBlank()) return emptyList()
        return listOf(main) + assistant.alternateGreetings
    }

    /** 整组宏解析（Default 线程纯 CPU）：候选空 / 助手缺失 → 空列表；每条独立解析器。 */
    suspend fun resolveGreetings(assistant: Assistant?): List<String> {
        val raw = rawGreetings(assistant)
        if (raw.isEmpty() || assistant == null) return emptyList()
        val profile: UserProfile = settingsRepo.userProfile.first()
        return withContext(Dispatchers.Default) { raw.map { resolveMacros(it, assistant, profile) } }
    }

    /**
     * 首发落库（守卫 + 错配重解析 + 写入，顺序即契约）：
     *  1. 快路径不在本层（调用方持预览态先判）；守卫先行——目标会话已有任何消息 → 拒播返回
     *     null（铁律「旧会话不动」，也先于错配重解析省一次宏解析）；
     *  2. 错配（[pendingAssistantId] 非空且 ≠ 目标助手）→ 按目标助手现场重解析，杜绝把旧助手的
     *     开场白错播进新会话；重解析后仍无开场白 → null；
     *  3. 整组播种，返回**当前选中版本行 id**；[GreetingPreview.selectedIndex] 落库前钳界。
     */
    suspend fun persistPending(
        sessionId: String,
        groupId: String,
        assistant: Assistant,
        pending: GreetingPreview,
        pendingAssistantId: String?,
    ): String? {
        if (messageRepo.hasAnyMessage(sessionId)) return null
        val mismatch = pendingAssistantId != null && pendingAssistantId != assistant.id
        val effective = if (mismatch) GreetingPreview(resolveGreetings(assistant)) else pending
        if (effective.isEmpty) return null
        return messageRepo.seedGreeting(
            sessionId = sessionId,
            groupId = groupId,
            texts = effective.texts,
            selectedIndex = effective.selectedIndex.coerceIn(effective.texts.indices),
            createdAt = System.currentTimeMillis(),
        ).id
    }

    /** 单条宏解析（每条独立解析器；解析失败退原文）。 */
    private fun resolveMacros(raw: String, a: Assistant, profile: UserProfile): String {
        val ctx = AssistantCardMapper.macroContextOf(a, profile)
        return TavernMacroResolver(ctx).apply(raw) ?: raw
    }
}
