package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.domain.chat.ChainWindow
import com.mine.minechat.core.domain.repository.MessageRepository
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 上下文压缩「插入摘要 → 展开」往返测试：驱动真实 MessageRepositoryImpl（经 TransactionRunner 绕开 Room）；
// 钉两条静默风险：折到非选中版本行 = 压缩静默失效；带着孩子删摘要行 = 级联删掉整段下游
class SummaryFoldRoundTripTest {

    // 事务直通：纯 JVM 没有事务可开；生产走 RoomTransactionRunner
    private class DirectTransaction : TransactionRunner {
        override suspend fun <R> run(block: suspend () -> R): R = block()
    }

    private class Fixture(initial: List<MessageEntity> = baseRows()) {
        val messages = FakeMessageDao(initial)
        val parts = FakeMessagePartDao(messages)
        val repo: MessageRepository =
            // 子代理孤儿扫除口：JVM 单测传空（扫除语义由 SQL 层负责）
            MessageRepositoryImpl(messages, parts, StubAttachmentRepository(), {}, DirectTransaction())

        // 走真实读路径（getTimeline）取选中链的 id 序列
        suspend fun chain(): List<String> = repo.getTimeline("s1").messages.map { it.id }

        suspend fun insertSummary(foldedToId: String, id: String = "S", sessionId: String = "s1") =
            repo.insertSummary(
                sessionId = sessionId,
                id = id,
                content = "前情摘要",
                foldedFromId = "u1",
                foldedToId = foldedToId,
                modelId = "m1",
            )
    }

    private companion object {
        // 基础链 g → u1 → a1 → u2 → a2，每条自成一版本组
        fun baseRows() = listOf(
            testMsg("g", parent = null, createdAt = 1),
            testMsg("u1", parent = "g", createdAt = 2),
            testMsg("a1", parent = "u1", createdAt = 3),
            testMsg("u2", parent = "a1", createdAt = 4),
            testMsg("a2", parent = "u2", createdAt = 5),
        )

        // 断言挂起调用被门卫拦下并带回异常消息（挂起上下文里比 assertThrows 直读）
        suspend fun assertBlocked(block: suspend () -> Unit): String {
            val ex = runCatching { block() }.exceptionOrNull()
            assertTrue(ex is IllegalStateException, "应抛 IllegalStateException，实际：$ex")
            return ex!!.message.orEmpty()
        }
    }

    @Test
    fun `往返 插入摘要再展开 逐行回到压缩前的原状`() = runBlocking {
        val f = Fixture()
        val beforeRows = f.messages.rows.toList()

        f.insertSummary(foldedToId = "a1", id = "S")
        assertEquals(
            listOf("g", "u1", "a1", "S", "u2", "a2"),
            f.chain(),
            "摘要应架在折叠点之后、原下游之前（链长 +1，其余逐条不动）",
        )

        f.repo.unfoldSummary("S")

        assertEquals(listOf("g", "u1", "a1", "u2", "a2"), f.chain(), "展开后选中链应回到压缩前的样子")
        assertEquals(
            beforeRows,
            f.messages.rows,
            "★ 不只是链相同：整张表的行**逐字段回到原状**（含 u2 的 parent_id 改挂回去、摘要行已消失）",
        )
    }

    @Test
    fun `展开只摘掉摘要行 不碰折叠点之后的整段对话`() = runBlocking {
        val f = Fixture()
        f.insertSummary(foldedToId = "a1", id = "S")

        // 前置断言：假 DAO 复刻 CASCADE，带着孩子直接删摘要行会级联删掉 u2/a2（证明危险真实存在）
        val probe = FakeMessageDao(f.messages.rows.toList())
        probe.deleteById("S")
        assertEquals(
            listOf("g", "u1", "a1"),
            probe.rows.map { it.id },
            "前置条件：摘要行下面挂着整条下游，直接删会级联删掉它（这正是禁用 delete 的原因）",
        )

        f.repo.unfoldSummary("S")
        assertEquals(
            listOf("g", "u1", "a1", "u2", "a2"),
            f.messages.rows.map { it.id },
            "展开必须把折叠点之后的整段对话原样留下",
        )
    }

    @Test
    fun `fork 多孩子时往返同样逐行还原`() = runBlocking {
        val f = Fixture(baseRows() + testMsg("uFork", parent = "a1", createdAt = 6))
        // 压缩前：a1 有两个孩子，遍历只走 createdAt 最早的那一支（u2）
        assertEquals(listOf("g", "u1", "a1", "u2", "a2"), f.chain())
        val beforeRows = f.messages.rows.toList()

        f.insertSummary(foldedToId = "a1", id = "S")
        // 整体改挂 ⇒ 旁支（uFork）跟着挪到摘要名下，但可见的仍是 u2 ⇒ 分支选择不变
        assertEquals(listOf("g", "u1", "a1", "S", "u2", "a2"), f.chain())

        f.repo.unfoldSummary("S")
        assertEquals(beforeRows, f.messages.rows, "旁支连同被选中的一支都要逐字段回到原状")
    }

    @Test
    fun `摘要行是一条带 Summary 分片的普通消息 折叠缝落在它身上`() = runBlocking {
        val f = Fixture()
        f.insertSummary(foldedToId = "a1", id = "S")

        val chain = f.repo.getTimeline("s1").messages
        val summary = chain.single { it.id == "S" }
        assertEquals(ChatRole.Assistant, summary.role, "摘要行是 Assistant 真消息行，分叉/切版本零特殊处理")
        val part = summary.parts.single()
        assertTrue(part is ChatMessagePart.Summary, "唯一分片应是 Summary，实际：$part")
        part as ChatMessagePart.Summary
        assertEquals("前情摘要", part.content)
        assertEquals("u1", part.foldedFromId, "折叠区间首端要落库（展开与「已折叠 N 条」都靠它）")
        assertEquals("a1", part.foldedToId, "折叠区间末端同上")
        assertEquals(3, ChainWindow.foldStartIndex(chain), "折叠缝 = 摘要行下标 ⇒ prompt/分页从它起算")
    }

    // —— 门卫：四条都必须抛异常，不许静默降级 ——

    @Test
    fun `折到非选中版本行 抛异常而不是静默失效`() = runBlocking {
        // a1 / a1b 同组两个版本，选中的是 a1b ⇒ u2 挂在 a1b 名下，遍历走到的是 a1b
        val rows = listOf(
            testMsg("g", parent = null, createdAt = 1),
            testMsg("u1", parent = "g", createdAt = 2),
            testMsg("a1", parent = "u1", group = "a1", version = 0, selected = false, createdAt = 3),
            testMsg("a1b", parent = "u1", group = "a1", version = 1, selected = true, createdAt = 4),
            testMsg("u2", parent = "a1b", createdAt = 5),
            testMsg("a2", parent = "u2", createdAt = 6),
        )

        // 前置断言：挂在非代表版本行下的摘要遍历走不到（压缩静默失效的真身）
        assertEquals(
            listOf("g", "u1", "a1b", "u2", "a2"),
            flattenTimeline(rows + testMsg("S", parent = "a1", createdAt = 99)).map { it.id },
            "前置条件：挂在非选中版本行下的摘要永远走不到（链在那里断掉、不报错）",
        )

        val msg = assertBlocked { Fixture(rows).insertSummary(foldedToId = "a1", id = "S") }
        assertTrue(msg.contains("不是当前选中版本"), "实际消息：$msg")
    }

    @Test
    fun `折到链尾 抛异常`() = runBlocking {
        val msg = assertBlocked { Fixture().insertSummary(foldedToId = "a2", id = "S") }
        assertTrue(msg.contains("无可保留的历史"), "实际消息：$msg")
    }

    @Test
    fun `跨会话折叠 抛异常`() = runBlocking {
        val msg = assertBlocked { Fixture().insertSummary(foldedToId = "a1", id = "S", sessionId = "s2") }
        assertTrue(msg.contains("不是传入的 s2"), "实际消息：$msg")
    }

    @Test
    fun `折叠点不存在 抛异常`() = runBlocking {
        val msg = assertBlocked { Fixture().insertSummary(foldedToId = "ghost", id = "S") }
        assertTrue(msg.contains("折叠区间末条消息不存在"), "实际消息：$msg")
    }

    // —— 展开侧的门卫 ——

    @Test
    fun `对普通消息调展开 抛异常而不是把它从链上抹掉`() = runBlocking {
        val f = Fixture()
        val msg = assertBlocked { f.repo.unfoldSummary("a1") }
        assertTrue(msg.contains("不是摘要行"), "实际消息：$msg")
        assertEquals(listOf("g", "u1", "a1", "u2", "a2"), f.chain(), "拒绝之后树必须一根毫毛没动")
    }

    @Test
    fun `展开不存在的摘要 抛异常`() = runBlocking {
        val msg = assertBlocked { Fixture().repo.unfoldSummary("ghost") }
        assertTrue(msg.contains("摘要行不存在"), "实际消息：$msg")
    }
}