package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessagePartEntity
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier

/**
 * `message_part.type` **读侧完备性**护栏：把「[MessagePartType] 的常量集」「显式样本表」「[toPart] 的读分支」
 * 三方对拍。
 *
 * 为什么需要：字面量本身已由 `MessagePartTypeContractTest` 焊死，但那锁不住**分支齐不齐**。读侧 `when` 必须带
 * `else`（旧版 APK 回读新版数据的收容所）⇒ 新增一个 type 却忘加读分支时，编译期无感、运行期无异常，
 * 表现只是该分片静默消失（行仍在库、消息看着少一段）。本文件让这种「漏一处」当场变红：
 *  - 新常量没有对应样本 → [新增 type 字面量无样本或无读分支即失败] 报「新增 type 无样本/无读分支」；
 *  - 有样本但 [toPart] 不认这个 type → [每个样本都读得回且运行时类型符合预期] 的非空断言失败（null = 被丢弃）。
 *
 * 反向（domain → 行 → domain）同表逐类往返，钉住写侧 `toPartEntity` 与读侧字段一一对应。
 */
class MessagePartTypeCoverageTest {

    /** 一个 type 的样本：常量名 ↔ 字面量 ↔ 造行工厂 ↔ 期望读回的 domain 分片。 */
    private class TypeSample(
        val constantName: String,
        val literal: String,
        val row: (id: String) -> MessagePartEntity,
        val domain: ChatMessagePart,
    )

    private companion object {

        /** **显式样本表**：新增 type 必须在这里补一行（漏了由首个用例点名报错）。 */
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
        )

        /** [MessagePartType] 的常量（Kotlin object 的 `const val` = 类上的 `static final String` 字段）。 */
        fun declaredConstants(): Map<String, String> =
            MessagePartType::class.java.declaredFields
                .filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java }
                .associate { it.name to (it.get(null) as String) }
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
                daos.partsOf("m1"),
                "${original.javaClass.simpleName} 往返后不等于原文（写侧或读侧漏了字段）",
            )
        }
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