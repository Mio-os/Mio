package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.MessageSelectionBody
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan

internal enum class K2Scene { SELECTION, TOOLS }

internal data class K2Fixture(
    val rows: List<ChatRow>,
    val messages: List<ChatMessage>,
    val bodies: Map<String, MessageSelectionBody>,
    val revision: Long,
)

// 有限、确定且离线的行样本。工具行只模拟展开后的几何，不冒充真实工具组件的 K4 验收。
internal fun k2Fixture(scene: K2Scene, appended: Int): K2Fixture {
    val revision = appended + 1L
    val rows = ArrayList<ChatRow>()
    val first = if (scene == K2Scene.SELECTION) (0..11).map { "首段 $it：重复短句，保留真实行身份。".repeat(3) }
        else listOf("工具阶段之前的正文。")
    val second = if (scene == K2Scene.SELECTION) (0 until 12 + appended).map { "后段 $it：重复短句，拖动部分选区。".repeat(3) }
        else (0 until appended).map { index ->
            (1..45).joinToString("\n") { line -> "Answer $index, line $line: 工具阶段后的正文。" }
        }
    val parts = mutableListOf<ChatMessagePart>(ChatMessagePart.Text(first.joinToString("\n\n")))
    fun chrome(key: String, text: String, role: SurfaceRole = SurfaceRole.NONE, segment: Int = 0) {
        rows += ChatRow(RowKey("sample", PartKey.Body(0), key), RowContentType.HEADER, revision, SourceSpan.EMPTY,
            GroupDecoration("sample", role, segment, true, true), RowPayload.ChromePayload(text))
    }
    fun body(texts: List<String>, part: Int) {
        var offset = 0
        texts.forEachIndexed { i, text ->
            rows += ChatRow(RowKey("sample", PartKey.Body(part), "body-$i"), RowContentType.PARAGRAPH,
                revision, SourceSpan(offset, offset + text.length),
                GroupDecoration("sample", SurfaceRole.ASSISTANT_BODY, part, i == 0, i == texts.lastIndex),
                RowPayload.PlainTextPayload(text))
            offset += text.length + 2
        }
    }
    chrome("header", "K2 消息 · 长按正文开始原位选字")
    body(first, 0)
    if (scene == K2Scene.TOOLS) repeat(31) { i ->
        parts += ChatMessagePart.Tool("sample-$i", "离线工具几何样本 $i", toolCallId = "tool-$i")
        chrome("tool-$i", "工具 ${i + 1}/31\n请求与结果展开后的高度样本。\n".repeat(2), SurfaceRole.PROCESS_CARD, i + 10)
    }
    if (second.isNotEmpty()) parts += ChatMessagePart.Text(second.joinToString("\n\n"))
    body(second, 1)
    val neighbourText = "另一条消息，独立选区。"
    val neighbour = ChatMessage("neighbour", ChatRole.Assistant, listOf(ChatMessagePart.Text(neighbourText)))
    if (scene == K2Scene.SELECTION) {
        chrome("actions", "操作栏 · 不参与正文选区")
        rows += ChatRow(RowKey(neighbour.id, PartKey.Body(0), "body-0"), RowContentType.PARAGRAPH, 1,
            SourceSpan(0, neighbourText.length), GroupDecoration(neighbour.id, SurfaceRole.ASSISTANT_BODY, 0, true, true),
            RowPayload.PlainTextPayload(neighbourText))
    }
    return K2Fixture(rows, listOfNotNull(ChatMessage("sample", ChatRole.Assistant, parts), neighbour.takeIf { scene == K2Scene.SELECTION }),
        mapOf("sample" to MessageSelectionBody(listOfNotNull(first.joinToString("\n\n"), second.takeIf { it.isNotEmpty() }?.joinToString("\n\n")), false, false),
            neighbour.id to MessageSelectionBody(listOf(neighbourText), false, false)), revision)
}
