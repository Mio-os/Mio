package com.mine.mio.feature.chat.message.parts

import com.mine.mio.feature.chat.pipeline.a2uiOrdinals
import com.mine.mio.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 卡序号契约单测（M2.5）：A2UI 宿主账本按卡序号记账，必须跨「流式态 → 落库回读态」稳定。
// 病根：落库收尾 finalParts 丢弃空白 Text 分片 ⇒ 绝对 partIndex 前移 ⇒ 旧账本对不上新下标 ⇒
// 从零重投 ⇒ 对已存在 surfaceId 重复 createSurface 被拒 ⇒ 回 home/退出重进后卡降级消失。
class A2uiOrdinalTest {

    private fun text(s: String) = ChatMessagePart.Text(s)
    private fun card(raw: String) = ChatMessagePart.A2ui(raw)

    @Test
    fun `卡序号按 A2ui 分片出现次序编号`() {
        val parts = listOf(text("前言"), card("<a>1</a>"), text("中间"), card("<a>2</a>"))
        assertEquals(mapOf(1 to 0, 3 to 1), parts.a2uiOrdinals())
    }

    @Test
    fun `空白正文被落库丢弃后卡序号不变（病根回归）`() {
        // 流式态：模型先吐换行再吐卡，换行自成空白 Text 分片
        val streaming = listOf(text("\n\n"), card("<a>1</a>"), text("正文"))
        // 落库回读态：finalParts 丢掉空白 Text，绝对下标全部前移
        val persisted = listOf(card("<a>1</a>"), text("正文"))
        assertEquals(1, streaming.a2uiOrdinals().keys.single(), "流式态卡在绝对下标 1")
        assertEquals(0, persisted.a2uiOrdinals().keys.single(), "回读态卡在绝对下标 0（漂移）")
        assertEquals(0, streaming.a2uiOrdinals().values.single(), "流式态卡序号 0")
        assertEquals(0, persisted.a2uiOrdinals().values.single(), "回读态卡序号仍 0——账本身份稳定")
    }

    @Test
    fun `多卡消息丢空白分片后各卡序号依旧一一对应`() {
        val streaming = listOf(text(" "), card("<a>1</a>"), text("\n"), card("<a>2</a>"), text("尾"))
        val persisted = listOf(card("<a>1</a>"), card("<a>2</a>"), text("尾"))
        assertEquals(listOf(0, 1), streaming.a2uiOrdinals().values.toList())
        assertEquals(listOf(0, 1), persisted.a2uiOrdinals().values.toList())
    }

    @Test
    fun `无卡消息返回空表`() {
        assertEquals(emptyMap<Int, Int>(), listOf(text("只有正文")).a2uiOrdinals())
        assertEquals(emptyMap<Int, Int>(), emptyList<ChatMessagePart>().a2uiOrdinals())
    }
}
