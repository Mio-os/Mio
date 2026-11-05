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

// 开场白播种域用例：候选裁决（主开场白空则整组不播，逐条独立宏解析）+ 首发落库（仅新会话，返回选中版本行 id）。
// 竞态编排与 UI 投影在 feature:chat ChatGreetingSeeder。
class GreetingSeeder(
    private val settingsRepo: SettingsRepository,
    private val messageRepo: MessageRepository,
) {

    // 原始候选：主开场白 + 备用（主空则整组不播）
    fun rawGreetings(assistant: Assistant?): List<String> {
        val main = assistant?.firstMessage.orEmpty()
        if (assistant == null || main.isBlank()) return emptyList()
        return listOf(main) + assistant.alternateGreetings
    }

    // 整组宏解析（Default 线程纯 CPU），候选空则返回空列表
    suspend fun resolveGreetings(assistant: Assistant?): List<String> {
        val raw = rawGreetings(assistant)
        if (raw.isEmpty() || assistant == null) return emptyList()
        val profile: UserProfile = settingsRepo.userProfile.first()
        return withContext(Dispatchers.Default) { raw.map { resolveMacros(it, assistant, profile) } }
    }

    // 首发落库：旧会话拒播返回 null；助手错配时按目标助手现场重解析；返回选中版本行 id。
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

    // 单条宏解析（解析失败退原文）
    private fun resolveMacros(raw: String, a: Assistant, profile: UserProfile): String {
        val ctx = AssistantCardMapper.macroContextOf(a, profile)
        return TavernMacroResolver(ctx).apply(raw) ?: raw
    }
}