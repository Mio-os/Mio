package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

// 生成中「待发送输入」的输入侧控制（对齐 DSH 双档队列）：输入框有内容即可发送，发送键只有一个。
// 生成中发送 = 排队（nextTurn，本轮完整收口后自动发出）；栏上 ↑ 升级为立即插话（nextStep，下一个步边界生效）；
// ✎ 修改 = 撤下回填输入框；✕ 删除 = 撤回。待发状态一律以队列快照为准（AgentFeedHub/内核 inbox），UI 直接订阅。
internal class ChatSteerController(
    private val uiState: MutableStateFlow<ChatUiState>,
    private val feed: AgentFeedHub,
) {

    // 生成中发送 = 排队（等整轮收口）。
    fun steer(): Boolean = queueNextTurn()

    // 排队入队：本轮完整收口后作为下一条用户消息送达。
    fun queueNextTurn(): Boolean {
        val s = uiState.value
        val sid = s.sessionId ?: return false
        val parts = partsOf(s)
        if (parts.isEmpty()) return false
        if (feed.followUp(sid, parts) == null) return false
        uiState.update { it.copy(draft = "", attachments = emptyList()) }
        return true
    }

    // 升级为立即插话（下一步生效）；false = 该条已不在队列里。
    fun promote(id: String): Boolean {
        val sid = uiState.value.sessionId ?: return false
        return feed.promote(sid, id)
    }

    // 撤回一条待发输入。
    fun remove(id: String): Boolean {
        val sid = uiState.value.sessionId ?: return false
        return feed.removePending(sid, id)
    }

    // 修改一条待发输入：撤下队列 + 文本回填输入框（附件也一起还回去）；false = 该条已被取走。
    fun edit(id: String): Boolean {
        val sid = uiState.value.sessionId ?: return false
        val parts = feed.removePendingParts(sid, id) ?: return false
        val text = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
        val attachments = parts.filterNot { it is ChatMessagePart.Text }
        uiState.update { it.copy(draft = text, attachments = attachments) }
        return true
    }

    private fun partsOf(s: ChatUiState): List<ChatMessagePart> = buildList {
        addAll(s.attachments)
        val text = s.draft.trim()
        if (text.isNotBlank()) add(ChatMessagePart.Text(text))
    }
}
