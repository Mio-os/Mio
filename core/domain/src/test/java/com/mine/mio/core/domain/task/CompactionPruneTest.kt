package com.mine.mio.core.domain.task

import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 压缩清理层（第一层）契约：保留最近 5 次 / 龄与体积双规则 / 参数截断 / 钉选豁免 / 净收益守卫 /
// 确定性（同链同输出）/ 不可变性（id 与类型不变）/ 巨块消息清理后回到触发线下。
class CompactionPruneTest {

    private fun toolMsg(
        id: String,
        contentTokens: Int,
        name: String = "web_search",
        args: String = """{"q":"x"}""",
    ) = ChatMessage(
        id = id,
        role = ChatRole.Assistant,
        parts = listOf(ChatMessagePart.Tool(name, content = "啊".repeat(contentTokens), arguments = args)),
    )

    private fun userMsg(id: String) =
        ChatMessage(id = id, role = ChatRole.User, parts = listOf(ChatMessagePart.Text("你好")))

    @Test
    fun `少于保留数不清理`() {
        val chain = (0 until 4).map { toolMsg("t$it", 500) }
        assertEquals(0, CompactionPrune.plan(chain).stubbedCalls)
    }

    @Test
    fun `按调用龄清理且保留最近五次`() {
        // 12 次调用：龄 11..0；保留龄 <5 的 5 次；龄 >10 或（大且龄 >3）⇒ 7 次被清
        val chain = (0 until 12).map { toolMsg("t$it", 2_500) }
        val plan = CompactionPrune.plan(chain)
        assertEquals(7, plan.stubbedCalls)
        assertTrue(plan.freedTokens > 0)
    }

    @Test
    fun `大结果优先清理_小结果不清理`() {
        // 6 次小结果：龄 5..0，只有龄 5 可清，但小结果被净收益守卫挡下
        val smallChain = (0 until 6).map { toolMsg("s$it", 4) }
        assertEquals(0, CompactionPrune.plan(smallChain).stubbedCalls)
        // 6 次大结果：龄 5 的大结果被清，其余 5 次保留
        val bigChain = (0 until 6).map { toolMsg("b$it", 2_500) }
        val plan = CompactionPrune.plan(bigChain)
        assertEquals(1, plan.stubbedCalls)
        assertTrue(plan.entries.single().messageIndex == 0)
    }

    @Test
    fun `参数超长截断且保留前缀`() {
        val args = "啊".repeat(3_000)
        val chain = (0 until 6).map { toolMsg("t$it", 2_500, args = args) }
        val plan = CompactionPrune.plan(chain)
        val view = CompactionPrune.apply(chain, plan)
        val pruned = view[0].parts.filterIsInstance<ChatMessagePart.Tool>().single()
        assertEquals(400 + CompactionPrune.ARG_CUT_MARKER.length, pruned.arguments.length)
        assertTrue(pruned.arguments.endsWith(CompactionPrune.ARG_CUT_MARKER))
        // 未清理的调用参数原样
        val kept = view[5].parts.filterIsInstance<ChatMessagePart.Tool>().single()
        assertEquals(args, kept.arguments)
    }

    @Test
    fun `钉选消息豁免`() {
        val chain = (0 until 12).map { toolMsg("t$it", 2_500) }
        val pinned = chain.mapTo(HashSet()) { it.id }
        assertEquals(0, CompactionPrune.plan(chain, pinned).stubbedCalls)
    }

    @Test
    fun `apply 保持 id 与类型不变且确定性`() {
        val chain = (0 until 12).map { toolMsg("t$it", 2_500) }
        val planA = CompactionPrune.plan(chain)
        val planB = CompactionPrune.plan(chain)
        assertEquals(planA, planB)
        val viewA = CompactionPrune.apply(chain, planA)
        val viewB = CompactionPrune.apply(chain, planB)
        assertEquals(viewA, viewB)
        assertEquals(chain.map { it.id }, viewA.map { it.id })
        viewA.forEachIndexed { i, msg ->
            assertEquals(chain[i].role, msg.role)
            assertEquals(1, msg.parts.size)
            assertTrue(msg.parts.single() is ChatMessagePart.Tool)
            assertEquals("web_search", (msg.parts.single() as ChatMessagePart.Tool).name)
        }
    }

    @Test
    fun `摘要行之前的工具不清理`() {
        // 摘要行把前史挡在发送窗口外：其上的工具调用不进请求，清了只虚增计数与释放量的口径
        val preSummary = (0 until 12).map { toolMsg("old$it", 2_500) }
        val summary = ChatMessage(
            id = "sum",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Summary("摘要", "f", "t")),
        )
        val window = (0 until 4).map { toolMsg("new$it", 2_500) }
        val chain = preSummary + summary + window

        val plan = CompactionPrune.plan(chain)

        // 窗口内只有 4 次调用，全部落在「保留最近 5 次」里 ⇒ 不清；
        // 若不按窗口收口，12 个前史大结果会全部被清（stubbed=12）——本用例反向钉死这一点
        assertEquals(0, plan.stubbedCalls)
        assertEquals(0, CompactionPrune.plan(window).stubbedCalls)
    }

    @Test
    fun `无清理项时视图原样返回`() {
        val chain = listOf(userMsg("u1"), toolMsg("t1", 10))
        val view = CompactionView.promptChain(chain)
        assertSame(chain, view)
    }

    @Test
    fun `巨块消息清理后视图降到触发线下`() {
        // 复现真机「一条大轮顶满窗口」：末尾一条 assistant 内含 64 次工具调用（每次 2500 token）
        val tools = (0 until 64).map { ChatMessagePart.Tool("browser_eval", content = "啊".repeat(2_500), arguments = """{"q":"x"}""") }
        val giant = ChatMessage(id = "a1", role = ChatRole.Assistant, parts = tools)
        val chain = listOf(
            userMsg("u0"),
            ChatMessage(id = "a0", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text("先前的回复"))),
            userMsg("u1"),
            giant,
        )

        val window = 200_000
        val line = CompressionPlanner.rulerTokens(window, 75)          // 150_000
        val raw = CompressionBudget.historyTokens(chain)
        assertTrue(raw > line, "原始链应越线：raw=$raw line=$line")

        val plan = CompactionPrune.plan(chain)
        assertEquals(59, plan.stubbedCalls)                            // 64 − 保留最近 5 次
        val view = CompactionPrune.apply(chain, plan)
        val viewBudget = CompressionBudget.historyTokens(view)
        assertTrue(viewBudget <= line, "清理后应回到线下：view=$viewBudget line=$line")

        // 清理后再走摘要层（手动档）：巨块被缩小后可选折叠前面历史
        val config = CompressConfig(
            modelId = "m1",
            windowTokens = window,
            triggerPercent = 75,
            keepPercent = 40,
            ratio = 30,
        )
        val decision = CompressionPlanner.decide(view, config, Trigger.Manual, viewBudget)
        assertTrue(decision is Decision.Compress, "清理后应可摘要，实际=$decision")
    }
}
