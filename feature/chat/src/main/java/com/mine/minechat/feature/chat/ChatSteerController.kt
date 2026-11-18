package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.SessionInbox
import com.mine.minechat.core.agent.pendingInputMessage
import com.mine.minechat.core.agent.pendingInputPreview
import com.mine.minechat.core.model.ChatMessagePart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

// 生成中「待发送输入」的输入侧控制（对齐 DSH 双档队列）：输入框有内容即可发送，发送键只有一个。
// 生成中发送 = 排队（nextTurn，整轮收口后由内核驱动器续跑消费）；栏上 ↑ 升级为立即插话
// （nextStep，下一个步边界生效）；✎ 修改 = 撤下回填输入框；✕ 删除 = 撤回。
// 队列一律直连内核会话 inbox（权威状态、跨 run 存活、随内核落盘）——不经在飞循环的
// attach/detach 登记窗口，任何时刻可入可撤（2026-11-13 单队列改造，AgentFeedHub 随之退役）。
internal class ChatSteerController(
    private val uiState: MutableStateFlow<ChatUiState>,
    // 内核会话级 inbox 取值口（宿主注入 turnKernel.inboxFor）。
    private val inboxOf: (String) -> SessionInbox,
) {

    // 生成中发送 = 排队（等整轮收口，内核驱动器续跑按 FIFO 消费）。
    fun steer(): Boolean = queueNextTurn()

    // 排队入队：草稿搬进队列，成功即清空输入框。
    fun queueNextTurn(): Boolean {
        val s = uiState.value
        val ok = queueNextTurn(s.draft, s.attachments)
        if (ok) uiState.update { it.copy(draft = "", attachments = emptyList()) }
        return ok
    }

    // 显式 parts 入队（插话重投递被门卫拦下时无损回排：排这条而不是当前草稿；不动草稿）。
    fun queueNextTurn(rawText: String, attachments: List<ChatMessagePart>): Boolean {
        val sid = uiState.value.sessionId ?: return false
        val parts = buildList {
            addAll(attachments)
            val text = rawText.trim()
            if (text.isNotBlank()) add(ChatMessagePart.Text(text))
        }
        if (parts.isEmpty()) return false
        inboxOf(sid).offerTurn(pendingInputMessage(parts), pendingInputPreview(parts), parts, context = com.mine.minechat.core.model.RunContext.user(sid))
        return true
    }

    // 升级为立即插话（下一步生效）；false = 该条已不在队列里。
    fun promote(id: String): Boolean {
        val sid = uiState.value.sessionId ?: return false
        return inboxOf(sid).promote(id)
    }

    // 撤回一条待发输入。
    fun remove(id: String): Boolean {
        val sid = uiState.value.sessionId ?: return false
        return inboxOf(sid).removeTurn(id) || inboxOf(sid).removeSteer(id)
    }

    // 修改一条待发输入：撤下队列 + 文本/附件回填输入框；false = 该条已被取走。
    // parts 缺失（重启恢复的存量项）由 PromptMessage 还原（Text+Image）。
    fun edit(id: String): Boolean {
        val sid = uiState.value.sessionId ?: return false
        val item = inboxOf(sid).removeAndGet(id) ?: return false
        val parts = item.parts ?: buildList {
            addAll(item.message.texts.map { ChatMessagePart.Text(it) })
            addAll(item.message.images.map { ChatMessagePart.Image(it.url) })
        }
        val text = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
        val attachments = parts.filterNot { it is ChatMessagePart.Text }
        uiState.update { it.copy(draft = text, attachments = attachments) }
        return true
    }
}
