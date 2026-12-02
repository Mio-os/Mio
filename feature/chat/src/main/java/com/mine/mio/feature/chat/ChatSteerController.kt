package com.mine.mio.feature.chat

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.attachments.localPathOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 生成中「待发送输入」的输入侧控制（对齐 DSH 双档队列）：输入框有内容即可发送，发送键只有一个。
// 生成中发送 = 排队（nextTurn，整轮收口后由内核驱动器续跑消费）；栏上 ↑ 升级为立即插话
// （nextStep，下一个步边界生效）；✎ 修改 = 撤下回填输入框；✕ 删除 = 撤回。
// 队列一律直连内核会话 inbox（权威状态、跨 run 存活、随内核落盘）——不经在飞循环的
// attach/detach 登记窗口，任何时刻可入可撤（2026-11-13 单队列改造，AgentFeedHub 随之退役）。
internal class ChatSteerController(
    private val uiState: MutableStateFlow<ChatUiState>,
    private val commands: com.mine.mio.core.domain.session.AgentCommands,
    private val scope: CoroutineScope,
    private val savedDrafts: com.mine.mio.feature.chat.viewstate.SessionDraftStore,
    private val onError: (String) -> Unit,
) {
    private class Draft(val sessionId: String, val text: String, val attachments: List<ChatMessagePart>) {
        var edited = false
    }

    private val waiting = mutableListOf<Draft>()
    // 编辑中的草稿可与已经接纳、尚未写入消息表的待发共用本地文件。
    private var sharedSession: String? = null
    private val sharedPaths = mutableSetOf<String>()

    fun hasWaiting(sessionId: String?) = waiting.any { it.sessionId == sessionId }

    fun referencesAttachment(path: String) =
        (uiState.value.sessionId == sharedSession && path in sharedPaths) ||
            waiting.any { draft -> draft.attachments.any { it.localPathOrNull() == path } }

    fun changeDraft(transform: (ChatUiState) -> ChatUiState) {
        val previous = uiState.getAndUpdate(transform)
        val current = uiState.value
        if (current.sessionId != null && (previous.draft != current.draft || previous.sessionId != current.sessionId)) {
            savedDrafts.set(current.sessionId, current.draft)
        }
        if (sharedPaths.isNotEmpty()) {
            if (sharedSession != current.sessionId || previous.attachments.isEmpty()) sharedPaths.clear()
            else if (current.attachments != previous.attachments) retainShared(current)
        }
        if (waiting.isEmpty()) return
        if (previous.draft != current.draft || previous.attachments != current.attachments) {
            waiting.forEach { if (it.sessionId == previous.sessionId) it.edited = true }
        }
    }

    fun queueNextTurn() {
        val state = uiState.value
        val sid = state.sessionId ?: return
        if (waiting.any { it.sessionId == sid && !it.edited && it.text == state.draft && it.attachments == state.attachments }) return
        val text = state.draft.trim()
        val parts = if (text.isEmpty()) state.attachments else state.attachments + ChatMessagePart.Text(text)
        if (parts.isEmpty()) return
        val draft = Draft(sid, state.draft, state.attachments)
        waiting += draft
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                if (commands.enqueue(sid, parts)) accepted(draft)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e.message ?: "消息排队失败")
            } finally {
                waiting.remove(draft)
            }
        }
    }

    private fun accepted(draft: Draft) {
        val current = uiState.value
        if (draft.edited && current.sessionId == draft.sessionId && draft.attachments.isNotEmpty()) {
            retainShared(current, draft.attachments)
        } else if (!draft.edited) {
            if (current.sessionId == draft.sessionId) {
                uiState.update { state ->
                    if (state.sessionId == draft.sessionId && state.draft == draft.text) {
                        savedDrafts.remove(draft.sessionId, draft.text)
                        state.copy(draft = "", attachments = emptyList())
                    } else state
                }
            } else savedDrafts.remove(draft.sessionId, draft.text)
            if (sharedPaths.isNotEmpty()) retainShared(uiState.value)
        }
    }

    private fun retainShared(state: ChatUiState, accepted: List<ChatMessagePart> = emptyList()) {
        if (sharedSession != state.sessionId) sharedPaths.clear()
        sharedSession = state.sessionId
        accepted.mapNotNullTo(sharedPaths) { it.localPathOrNull() }
        sharedPaths.retainAll(state.attachments.mapNotNullTo(mutableSetOf()) { it.localPathOrNull() })
    }

    // 撤回一条待发输入。
    fun remove(id: String): Boolean {
        val sid = uiState.value.sessionId ?: return false
        return commands.removePending(sid, id)
    }

    // 修改一条待发输入：撤下队列 + 文本/附件回填输入框；false = 该条已被取走。
    // parts 缺失（重启恢复的存量项）由 PromptMessage 还原（Text+Image）。
    fun edit(id: String): Boolean {
        val sid = uiState.value.sessionId ?: return false
        val parts = commands.takePending(sid, id) ?: return false
        val text = parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
        val attachments = parts.filterNot { it is ChatMessagePart.Text }
        changeDraft { it.copy(draft = text, attachments = attachments) }
        return true
    }
}
