package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * 生成中「插话 / 排队」的输入侧控制（自 `ChatSendCoordinator` 拆出，守单 .kt 300 硬门）。
 *
 * 状态机（用户拍板）：
 * - 空闲：输入区按钮 = ↑ 普通发送；
 * - 生成中 + 草稿有字：↑ = **插话**（进当前回合，草稿清空）；
 * - 投递成功后：按钮变 ↓ = **取消插话**（撤回该条，草稿/附件原样还回输入框）；
 * - 该条被**送达**后（本轮收口 → 作为新用户消息发出）：↓ 自动失效（`undoable` 回 false，按钮回 ↑）。
 *
 * 「排队」（followup）是另一条路：本回合收口后自动开新一轮，与插话互不覆盖。
 */
/** 撤回结果：三态必须分清——「已发出」和「撤回成功」在 UI 上是完全不同的事实。 */
internal enum class SteerUndoResult { NONE, REMOVED, TOO_LATE }

internal class ChatSteerController(
    private val uiState: MutableStateFlow<ChatUiState>,
    private val feed: AgentFeedHub,
) {

    /** 刚插入的插话（id + 原始 parts）：撤回时把文本/附件原样还给输入框。 */
    private var lastSteer: Pair<String, List<ChatMessagePart>>? = null
    private val _undoable = MutableStateFlow(false)

    /** true = 有可撤回的插话 ⇒ 输入区按钮显示「↓ 取消插话」。 */
    val undoable: StateFlow<Boolean> = _undoable

    /**
     * 供 UI 在重组时现取（不用流）：该条是否还「未被消费」。
     * 生成期 uiState 每个 delta 都在变 ⇒ 重组足够频繁，消费后按钮会及时回到 ↑。
     */
    fun canUndo(): Boolean {
        val pending = lastSteer ?: return false
        val sid = uiState.value.sessionId ?: return false
        val alive = feed.hasSteer(sid, pending.first)
        if (!alive) {
            lastSteer = null
            _undoable.value = false
        }
        return alive
    }

    fun steer(): Boolean {
        val s = uiState.value
        val sid = s.sessionId ?: return false
        val parts = partsOf(s)
        if (parts.isEmpty()) return false
        val id = feed.steer(sid, parts) ?: return false
        lastSteer = id to parts
        _undoable.value = true
        // 上屏：本轮内先给一条临时用户气泡（立即反馈 + 可撤回）；本轮收口后插话被送达为真用户消息
        val bubble = ChatMessage(id = "steer-$id", role = ChatRole.User, parts = parts, swipeGroupId = "steer-$id")
        uiState.update {
            it.copy(pendingSteers = it.pendingSteers + bubble, draft = "", attachments = emptyList())
        }
        return true
    }

    /**
     * 该条插话已被送达（队列取走 → 宿主发出）：精确摘掉它的临时气泡让位真行；
     * 若正是 lastSteer，撤回状态一并作废（此时 feed.hasSteer 已为 false）。
     */
    fun onDelivered(id: String) {
        if (lastSteer?.first == id) {
            lastSteer = null
            _undoable.value = false
        }
        uiState.update { it.copy(pendingSteers = it.pendingSteers.filterNot { m -> m.id == "steer-$id" }) }
    }

    fun undo(): SteerUndoResult {
        val pending = lastSteer ?: return SteerUndoResult.NONE
        val sid = uiState.value.sessionId ?: return SteerUndoResult.NONE
        val removed = feed.removeSteer(sid, pending.first)
        lastSteer = null
        _undoable.value = false
        // 已发出（被下一步消费）：事实是「收不回来了」——不能静默装作撤消成功
        if (!removed) return SteerUndoResult.TOO_LATE
        val text = pending.second.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }
        val attachments = pending.second.filterNot { it is ChatMessagePart.Text }
        uiState.update {
            it.copy(
                draft = text,
                attachments = attachments,
                pendingSteers = it.pendingSteers.filterNot { m -> m.id == "steer-${pending.first}" },
            )
        }
        return SteerUndoResult.REMOVED
    }

    fun queueNextTurn(): Boolean {
        val s = uiState.value
        val sid = s.sessionId ?: return false
        val parts = partsOf(s)
        if (parts.isEmpty()) return false
        if (!feed.followUp(sid, parts)) return false
        uiState.update { it.copy(draft = "", attachments = emptyList()) }
        return true
    }

    private fun partsOf(s: ChatUiState): List<ChatMessagePart> = buildList {
        addAll(s.attachments)
        val text = s.draft.trim()
        if (text.isNotBlank()) add(ChatMessagePart.Text(text))
    }
}