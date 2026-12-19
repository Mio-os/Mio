package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.MessagePartEntity
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier

// message_part.type 读侧完备性护栏：常量集 ↔ 显式样本表 ↔ toPart 读分支三方对拍，
// 新增 type 无样本或无读分支即失败；反向往返钉住写读两侧字段一一对应
class MessagePartTypeCoverageTest {

    // 一个 type 的样本：常量名 ↔ 字面量 ↔ 造行工厂 ↔ 期望读回的 domain 分片
    private class TypeSample(
        val constantName: String,
        val literal: String,
        val row: (id: String) -> MessagePartEntity,
        val domain: ChatMessagePart,
    )

    private companion object {

        // 显式样本表：新增 type 必须在这里补一行（漏了由首个用例点名报错）
        val SAMPLES: List<TypeSample> = listOf(
            TypeSample(
                constantName = "THINKING",
                literal = MessagePartType.THINKING,
                row = { id ->
                    MessagePartEntity(id, "m1", MessagePartType.THINKING, 0, "推理", createdAt = 7L, finishedAt = 9L)
                },
                domain = ChatMessagePart.Thinking("推理", createdAt = 7L, finishedAt = 9L),
            ),
            TypeSample(
                constantName = "TOOL",
                literal = MessagePartType.TOOL,
                row = { id ->
                    MessagePartEntity(id, "m1", MessagePartType.TOOL, 0, "结果", "search", arguments = """{"q":"x"}""")
                },
                domain = ChatMessagePart.Tool("search", content = "结果", arguments = """{"q":"x"}"""),
            ),
            TypeSample(
                constantName = "TEXT",
                literal = MessagePartType.TEXT,
                row = { id -> MessagePartEntity(id, "m1", MessagePartType.TEXT, 0, "正文") },
                domain = ChatMessagePart.Text("正文"),
            ),
            TypeSample(
                constantName = "IMAGE",
                literal = MessagePartType.IMAGE,
                row = { id -> MessagePartEntity(id, "m1", MessagePartType.IMAGE, 0, "file://a.png") },
                domain = ChatMessagePart.Image("file://a.png"),
            ),
            TypeSample(
                constantName = "DOCUMENT",
                literal = MessagePartType.DOCUMENT,
                row = { id -> MessagePartEntity(id, "m1", MessagePartType.DOCUMENT, 0, "file://a.txt", "a.txt") },
                domain = ChatMessagePart.Document("file://a.txt", "a.txt"),
            ),
            TypeSample(
                constantName = "SUMMARY",
                literal = MessagePartType.SUMMARY,
                row = { id ->
                    MessagePartEntity(
                        id = id,
                        messageId = "m1",
                        type = MessagePartType.SUMMARY,
                        index = 0,
                        content = "已折叠 u1~a1",
                        createdAt = 5L,
                        foldedFromId = "u1",
                        foldedToId = "a1",
                    )
                },
                domain = ChatMessagePart.Summary("已折叠 u1~a1", "u1", "a1", createdAt = 5L),
            ),
            TypeSample(
                constantName = "DELIVERABLE",
                literal = MessagePartType.DELIVERABLE,
                row = { id -> MessagePartEntity(id, "m1", MessagePartType.DELIVERABLE, 0, "file://report.json", "本周统计报表") },
                domain = ChatMessagePart.Deliverable("file://report.json", "本周统计报表"),
            ),
            TypeSample(
                constantName = "WEB_SEARCH",
                literal = MessagePartType.WEB_SEARCH,
                row = { id -> MessagePartEntity(id, "m1", MessagePartType.WEB_SEARCH, 0, """{"channel":"OPENAI","used":true}""") },
                domain = ChatMessagePart.WebSearch(NativeSearchReport(NativeWebSearch.OPENAI, true)),
            ),
            TypeSample(
                constantName = "A2UI",
                literal = MessagePartType.A2UI,
                row = { id -> MessagePartEntity(id, "m1", MessagePartType.A2UI, 0, "<a2ui-json>[1]</a2ui-json>") },
                domain = ChatMessagePart.A2ui("<a2ui-json>[1]</a2ui-json>"),
            ),
            TypeSample(
                constantName = "MCP_APP",
                literal = MessagePartType.MCP_APP,
                row = { id ->
                    MessagePartEntity(
                        id, "m1", MessagePartType.MCP_APP, 0,
                        """{"serverId":"s1","toolName":"create_view","resourceUri":"ui://excalidraw/mcp-app.html","title":"画板","arguments":"{}","resultJson":"{}"}""",
                    )
                },
                domain = ChatMessagePart.McpApp("s1", "create_view", "ui://excalidraw/mcp-app.html", "画板", "{}", "{}"),
            ),
            TypeSample(
                constantName = "HOOK",
                literal = MessagePartType.HOOK,
                row = { id ->
                    MessagePartEntity(
                        id, "m1", MessagePartType.HOOK, 0,
                        """{"hookId":"plugin.review","stage":"turn/before","title":"并行审校","detail":"注入 1 段上下文","status":"completed","durationMs":42,"running":false}""",
                    )
                },
                domain = ChatMessagePart.Hook("plugin.review", "turn/before", "并行审校", "注入 1 段上下文", "completed", 42L, false),
            ),
            TypeSample(
                constantName = "NATIVE_STATE",
                literal = MessagePartType.NATIVE_STATE,
                row = { id ->
                    MessagePartEntity(
                        id, "m1", MessagePartType.NATIVE_STATE, 0,
                        """{"protocol":"claude","originProviderId":"p1","originModelId":"claude-sonnet-4-6","payload":{"type":"thinking","signature":"sig_1"},"blockOrder":["native","text"]}""",
                    )
                },
                domain = ChatMessagePart.NativeState(
                    protocol = "claude",
                    originProviderId = "p1",
                    originModelId = "claude-sonnet-4-6",
                    payload = buildJsonObject {
                        put("type", "thinking")
                        put("signature", "sig_1")
                    },
                    blockOrder = listOf("native", "text"),
                ),
            ),
        )

        // MessagePartType 的常量（object 的 const val = 类上的 static final String 字段）
        fun declaredConstants(): Map<String, String> =
            MessagePartType::class.java.declaredFields
                .filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java }
                .associate { it.name to (it.get(null) as String) }
    }

    @Test
    fun `Gemini grounding 数据只保留历史占位`() {
        val report = NativeSearchReport(NativeWebSearch.GEMINI, true, suggestionsHtml = "<div>source</div>", answer = "grounded")
        val row = ChatMessagePart.WebSearch(report).toPartEntity("p", "m", 0)
        assertEquals(ChatMessagePart.WebSearch(NativeSearchReport(NativeWebSearch.GEMINI, true)), row.toPart())
    }

    @Test
    fun `新增 type 字面量无样本或无读分支即失败`() {
        val declared = declaredConstants()
        assertTrue(declared.isNotEmpty(), "反射没取到 MessagePartType 的常量，本护栏失效：$declared")

        val sampled = SAMPLES.map { it.constantName }.toSet()
        val unsampled = declared.keys - sampled
        assertTrue(
            unsampled.isEmpty(),
            "新增 type 无样本/无读分支：$unsampled —— 请在 SAMPLES 补一行样本，" +
                "并确认 MessagePartMapping.toPart 认识该 type（漏分支 = 该分片静默丢弃）",
        )
        val unknownNames = sampled - declared.keys
        assertTrue(unknownNames.isEmpty(), "样本表指向了不存在的常量：$unknownNames")

        for (s in SAMPLES) {
            assertEquals(
                s.literal,
                declared[s.constantName],
                "样本 ${s.constantName} 的字面量与 MessagePartType.${s.constantName} 不一致" +
                    "（改名 = 存量行失配，属 MessagePartTypeContractTest 的地盘）",
            )
        }
    }

    @Test
    fun `每个样本都读得回且运行时类型符合预期`() {
        for (s in SAMPLES) {
            val part = s.row("p1").toPart()
                ?: fail("type='${s.literal}' 没有读分支：toPart 返回 null，该分片会被静默丢弃")
            assertEquals(s.domain::class, part::class, "type='${s.literal}' 读回的运行时类型与预期不符")
        }
    }

    @Test
    fun `每个 domain 分片经落库读回后与原文相等`() = runBlocking {
        val daos = FakeMessagePartDao(FakeMessageDao())
        for (s in SAMPLES) {
            val original = s.domain
            daos.persistParts("m1", listOf(original))
            assertEquals(
                listOf(original),
                StoredMessageParts(daos.getByMessage("m1"), 1).read(testMsg("m1")).parts,
                "${original.javaClass.simpleName} 往返后不等于原文（写侧或读侧漏了字段）",
            )
        }
    }

    @Test
    fun `云端稳定图片引用经过消息映射原样读回`() = runBlocking {
        val reference = "mio-media://v1/storage-id/asset-id"
        val image = ChatMessagePart.Image(reference)
        val entity = image.toPartEntity("image-id", "message-id", 0)
        assertEquals(image, entity.toPart())
    }

    @Test
    fun `未知 type 丢弃分片并留一行 W，已知分片零日志`() {
        val sink = CapturingLogSink()
        var unknown: ChatMessagePart? = null
        MineLog.install(sink)
        try {
            unknown = MessagePartEntity("p9", "m1", "video", 0, "x").toPart()
            for (s in SAMPLES) s.row("p1").toPart()
        } finally {
            MineLog.reset()
        }

        assertNull(unknown, "未知 type 必须丢弃为 null：这是「旧版 APK 回读新版数据」的收容所，行仍留在库")
        assertEquals(1, sink.lines.size, "读取路径只该在未知 type 那条记日志：${sink.lines}")
        val line = sink.lines.single()
        assertTrue(line.startsWith("W/MessagePart"), "级别/标签不符：$line")
        assertTrue(line.contains("video") && line.contains("m1"), "日志缺 type 值或 messageId 线索：$line")
    }
}
