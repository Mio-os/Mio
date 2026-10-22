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

/**
 * 上下文压缩「**插入摘要 → 展开**」往返测试（阶段 1⁺a / 1⁺b）。
 *
 * 为什么必须有这条：`方案.md` §4.1 写着「展开 = 反向再调一次 `reparentChildren` + 删摘要行」——
 * 在写本文件之前，那句话**没有任何测试验证过**，是断言不是事实。本文件驱动的是**真实的
 * `MessageRepositoryImpl`**（经 [TransactionRunner] 注入缝绕开 Room），不是逻辑副本。
 *
 * 一并焊死的两条**静默型**风险（不报错，只是不对）：
 *  - 折到**非选中版本行** ⇒ 摘要挂在遍历走不到的地方 ⇒ 压缩静默失效（prompt 一条没变、不报错）；
 *  - 摘要行下面挂着整条下游，而 `parent_id` 自引用是 `ON DELETE CASCADE` ⇒ 「带着孩子删摘要行」
 *    = 删掉折叠点之后的**整段对话**（本方案里唯一会丢用户数据的操作）。
 *
 * 用例的写法是「**先证明危险真实存在（前置断言），再证明本实现躲开了它**」——少了前半句，
 * 后半句可能只是假绿（见 [RepositoryTestSupport] 里关于「假 DAO 必须实现级联」的说明）。
 */
class SummaryFoldRoundTripTest {

    /** 事务直通：纯 JVM 没有事务可开；生产走 `RoomTransactionRunner`。 */
    private class DirectTransaction : TransactionRunner {
        override suspend fun <R> run(block: suspend () -> R): R = block()
    }

    private class Fixture(initial: List<MessageEntity> = baseRows()) {
        val messages = FakeMessageDao(initial)
        val parts = FakeMessagePartDao(messages)
        val repo: MessageRepository =
            // 子代理孤儿扫除口（v36）：JVM 单测传空——扫除语义由 SQL 层与装配负责
            MessageRepositoryImpl(messages, parts, StubAttachmentRepository(), {}, DirectTransaction())

        /** 走**真实读路径**（`getTimeline`）取选中链的 id 序列。 */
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
        /** `g → u1 → a1 → u2 → a2`，每条自成一版本组（与仓储写入时的默认形态一致）。 */
        fun baseRows() = listOf(
            testMsg("g", parent = null, createdAt = 1),
            testMsg("u1", parent = "g", createdAt = 2),
            testMsg("a1", parent = "u1", createdAt = 3),
            testMsg("u2", parent = "a1", createdAt = 4),
            testMsg("a2", parent = "u2", createdAt = 5),
        )

        /**
         * 断言挂起调用被门卫拦下，并把异常消息带出来（用例失败时能直接看到是哪一条门卫放行了）。
         * 不用 `assertThrows`：它在挂起上下文里只能靠再套一层 `runBlocking`，读起来更绕。
         */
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

        // 前置断言：先证明这条危险是真的 —— 假 DAO 忠实复刻了 SQLite 的 CASCADE，带着孩子直接删摘要行
        // 会顺着 parent_id 一路删掉 u2 / a2。少了这句，下面那句可能只是假绿。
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

    // —— 门卫（1⁺a）：四条都必须**抛异常**，不许静默降级 ——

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

        // 前置断言：把摘要挂在**非代表**版本行下，遍历根本走不到它 —— 这就是「压缩静默失效」的真身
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