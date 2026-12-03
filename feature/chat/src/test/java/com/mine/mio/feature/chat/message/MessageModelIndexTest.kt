package com.mine.mio.feature.chat.message

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.feature.chat.ChatTimelineStore
import com.mine.mio.feature.chat.ChatUiState
import com.mine.mio.feature.chat.PendingSend
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// 消息头「按条取模型」契约（2026-11-14 用户报：切模型后历史气泡的图标/名称全被改写）。
// 真值链：message.modelId 落库 → MessageModelIndex 查表 → 消息头用它；未命中才回落当前模型。
class MessageModelIndexTest {

    private fun model(id: String, wire: String, name: String) =
        ModelInfo(id = id, wireId = wire, name = name, providerId = "p1")

    @Test
    fun `按消息自己的模型主键取到当时那个模型`() {
        val index = messageModelIndex(listOf(model("m1", "kimi", "Kimi"), model("m2", "grok", "Grok")))
        assertEquals("Kimi", index["m1"]?.displayName)
        assertEquals("Grok", index["m2"]?.displayName)
    }

    @Test
    fun `未命中与空 id 返回 null 交由调用方回落当前模型`() {
        val index = messageModelIndex(listOf(model("m1", "kimi", "Kimi")))
        assertNull(index[null], "用户行/旧数据无 modelId")
        assertNull(index["已删除的模型"], "模型被删后不得凭空捏一个")
        assertNull(MessageModelIndex.Empty["m1"])
    }

    @Test
    fun `切模型不改写历史消息的模型身份`() {
        // 旧消息仍指向 m1（Kimi）；用户此刻已切到 m2 ⇒ 查表结果恒是 Kimi
        val index = messageModelIndex(listOf(model("m1", "kimi", "Kimi"), model("m2", "grok", "Grok")))
        assertEquals("kimi", index["m1"]?.wireId)
        assertEquals("grok", index["m2"]?.wireId)
    }

    @Test
    fun `在飞气泡带本轮模型身份`() {
        val store = ChatTimelineStore(MutableStateFlow(ChatUiState(sessionId = "s1"))) { it() }
        val user = ChatMessage("user_r1", ChatRole.User, listOf(ChatMessagePart.Text("hi")))
        store.beginSend("s1", PendingSend("r1", user, assistantId = "a1", modelId = "m1", createdAt = 10L))
        store.onReplyStarted("s1", "r1")
        store.submitParts("s1", "r1", listOf(ChatMessagePart.Text("流式正文")))
        assertEquals("m1", store.uiState.value.messages.last().modelId, "流式气泡也要显自己那轮的模型，否则落库瞬间会跳变")

        val replaced = ChatTimelineStore.upsertMessage(
            listOf(ChatMessage(id = "r1", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text("旧内容")), modelId = "m2")),
            store.uiState.value.messages.last(),
        )
        assertEquals("m1", replaced.single().modelId, "基底已含 replyId ⇒ 原位替换为该轮模型")
    }

    @Test
    fun `无模型的在飞气泡不伪造身份`() {
        val store = ChatTimelineStore(MutableStateFlow(ChatUiState(sessionId = "s1"))) { it() }
        store.onReplyStarted("s1", "r1")
        store.submitParts("s1", "r1", listOf(ChatMessagePart.Text("流式正文")))
        assertNull(store.uiState.value.messages.last().modelId)
    }
}
