package com.mine.mio.core.domain.toolloop

import com.mine.mio.core.model.NativeBlock
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ToolCall
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

// 轮间瘦身单测：清旧配对完整、system 不动、切分/组装不产孤儿。
internal class ToolLoopCompactorTest {

    private fun call(id: String) = ToolCall(id, "workenv_shell", JsonObject(mapOf("cmd" to JsonPrimitive("ls"))))

    private fun toolMsg(id: String, text: String) = PromptMessage("tool", listOf(text), toolCallId = id, toolName = "workenv_shell")

    private fun assistantMsg(text: String, vararg calls: ToolCall) =
        PromptMessage("assistant", listOf(text), toolCalls = calls.toList())

    // 三轮完整回环测试历史。
    private fun loopHistory() = listOf(
        PromptMessage("system", listOf("你是工作助手")),
        PromptMessage("user", listOf("帮我整理工作区")),
        assistantMsg("我先看一下目录", call("c1")),
        toolMsg("c1", "result-1".repeat(400)),
        assistantMsg("再看一个文件", call("c2")),
        toolMsg("c2", "result-2".repeat(400)),
        assistantMsg("继续搜索", call("c3")),
        toolMsg("c3", "result-3".repeat(400)),
        assistantMsg("最后读一下", call("c4")),
        toolMsg("c4", "result-4".repeat(400)),
    )

    @Test
    fun `清旧只动文本 - 条数 配对 nativeBlocks 全不动`() {
        val origin = loopHistory()
        val cleared = ToolLoopCompactor.clearOldToolResults(origin, keepPairs = 3)
        assertEquals(origin.size, cleared.size)
        // 4 个 tool 消息保最近 3 个 → 只清最早的 t1；t2/t3/t4 原文保留
        assertEquals(ToolLoopCompactor.CLEARED_PLACEHOLDER, cleared[3].texts.single())
        assertEquals("result-2".repeat(400), cleared[5].texts.single())
        assertEquals("result-3".repeat(400), cleared[7].texts.single())
        assertEquals("result-4".repeat(400), cleared[9].texts.single())
        // 配对字段原样（孤儿配对 = 三协议 400）
        assertEquals("c1", cleared[3].toolCallId)
        assertEquals("workenv_shell", cleared[3].toolName)
        // assistant 消息（正文 + 调用）一字不动
        assertEquals(origin[2], cleared[2])
        assertEquals(origin[4], cleared[4])
        assertEquals(origin[6], cleared[6])
        assertEquals(origin[8], cleared[8])
        // system / user 不动
        assertEquals(origin[0], cleared[0])
        assertEquals(origin[1], cleared[1])
    }

    @Test
    fun `nativeBlocks 不被清旧碰`() {
        val block = NativeBlock(
            protocol = com.mine.mio.core.model.ProviderType.Claude,
            payload = JsonObject(mapOf("type" to JsonPrimitive("thinking"))),
        )
        val origin = listOf(
            PromptMessage("system", listOf("s")),
            assistantMsg("旧轮", call("c0")),
            PromptMessage("assistant", listOf("旧轮思考"), nativeBlocks = listOf(block)),
            toolMsg("c0", "old-result"),
            assistantMsg("新轮", call("c1")),
            toolMsg("c1", "new-result"),
            assistantMsg("收尾"),
        )
        val cleared = ToolLoopCompactor.clearOldToolResults(origin, keepPairs = 1)
        // c0 是最早的 tool 消息 → 被清；其伴随 nativeBlocks 的 assistant 消息原样保留（保守版：不碰思考块）
        assertEquals(listOf(block), cleared[2].nativeBlocks)
        assertEquals(ToolLoopCompactor.CLEARED_PLACEHOLDER, cleared[3].texts.single())
        assertEquals("new-result", cleared[5].texts.single())
    }

    @Test
    fun `tool 消息不多于保留数 - 原样返回`() {
        val origin = loopHistory().take(6) // 只有一个完整对
        val cleared = ToolLoopCompactor.clearOldToolResults(origin, keepPairs = 3)
        assertSame(origin, cleared)
    }

    @Test
    fun `切分 - system 原样保住 尾部保整对不切孤儿`() {
        // 每个 tool 结果 ≈1066 token；retain=2500 自尾累加到 t2 达标，落点是 tool
        // ⇒ 向前扩吃进 a2，tailStart = 3
        val origin = loopHistory()
        val split = ToolLoopCompactor.splitForCompact(origin, retainTokens = 2500)!!
        assertEquals(listOf(origin[0]), split.system)
        assertEquals(3, split.prefix.size) // user + a1 + t1
        assertEquals(6, split.tail.size) // a2..t4（整对）
        assertEquals("assistant", split.tail.first().role) // 边界没切在 tool 上
    }

    @Test
    fun `切分边界落在 tool 上 - 向前扩吃进 assistant 伙伴`() {
        // retain 极小 ⇒ 只累到最后一条 tool 就达标，落点必是 tool ⇒ 必须前移吃进它的 assistant
        val body = mutableListOf<PromptMessage>()
        body += PromptMessage("user", listOf("任务"))
        body += assistantMsg("a1", call("x1"))
        body += toolMsg("x1", "r1")
        body += assistantMsg("a2", call("x2"))
        body += toolMsg("x2", "r2")
        val messages = listOf(PromptMessage("system", listOf("s"))) + body
        val split = ToolLoopCompactor.splitForCompact(messages, retainTokens = 1)!!
        // 尾部首条永非 tool（孤儿结果 = 三协议 400）
        assertEquals("assistant", split.tail.first().role)
        assertEquals(3, split.prefix.size) // user + a1 + t1
        assertEquals(2, split.tail.size) // a2 + t2
    }

    @Test
    fun `保留预算覆盖整条链 - 不切`() {
        val origin = loopHistory()
        // 整链 body 估算远小于 100 万 token ⇒ tailStart 落到 0 ⇒ 无可摘要前缀 ⇒ null
        assertNull(ToolLoopCompactor.splitForCompact(origin, retainTokens = 1_000_000))
    }

    @Test
    fun `按 token 累加而不是按条数选边界`() {
        // 两条 tool：一条短、一条长。retain 取「只够长的那条 + 一点」⇒ 边界应按 token 落，
        // 而不是机械地保最后 N 条。
        val messages = listOf(
            PromptMessage("system", listOf("s")),
            PromptMessage("user", listOf("任务")),
            assistantMsg("短", call("s1")),
            toolMsg("s1", "短结果"),                          // ≈1 token
            assistantMsg("长", call("l1")),
            toolMsg("l1", "x".repeat(3000)),                  // 1000 token
        )
        // retain = 900：自尾累加长结果(1000) ≥ 900 即达标 ⇒ 落点 = 那条 tool ⇒ 前移吃进 assistant
        val split = ToolLoopCompactor.splitForCompact(messages, retainTokens = 900)!!
        assertEquals(2, split.tail.size) // assistant(长) + tool(长)
        assertEquals(3, split.prefix.size) // user + 短对里的 assistant + 短结果
    }

    @Test
    fun `组装 - system 原样 + user 摘要行 + tail 原样`() {
        val origin = loopHistory()
        val split = ToolLoopCompactor.splitForCompact(origin, retainTokens = 2500)!!
        val out = ToolLoopCompactor.assembleCompacted(split, "摘要正文")
        // prefix 被摘要行**替换**（不是并列）：总数 = system + 摘要 1 + tail
        assertEquals(split.system.size + 1 + split.tail.size, out.size)
        assertEquals(origin[0], out[0]) // system
        assertEquals("user", out[1].role)
        assertEquals(ToolLoopCompactor.SUMMARY_PREFIX + "摘要正文", out[1].texts.single())
        assertEquals(split.tail, out.subList(2, out.size)) // tail 原样（含配对）
    }

    @Test
    fun `超大单条工具结果零 LLM 中段裁剪保头保尾`() {
        val huge = "H".repeat(5_000) + "M".repeat(6_000) + "T".repeat(2_000)
        val messages = listOf(
            PromptMessage("system", listOf("s")),
            PromptMessage("user", listOf("u")),
            assistantMsg("a", call("c1")),
            toolMsg("c1", huge),
        )
        val pruned = ToolLoopCompactor.pruneLargeToolResults(messages)
        val text = pruned[3].texts.single()
        assertEquals("c1", pruned[3].toolCallId)
        assertEquals("workenv_shell", pruned[3].toolName)
        assertEquals(true, text.startsWith("H".repeat(ToolLoopCompactor.LAST_RESULT_HEAD_CHARS)))
        assertEquals(true, text.endsWith("T".repeat(ToolLoopCompactor.LAST_RESULT_TAIL_CHARS)))
        assertEquals(true, text.contains(ToolLoopCompactor.PRUNED_MIDDLE_MARKER))
    }

    @Test
    fun `shrinkIfNeeded 渐进递减清旧而非递增放回`() = kotlinx.coroutines.runBlocking {
        // 5 条工具结果，每条 3000 字符（~1000 token）；窗口 4000 → triggerLine = 3200。
        // 从 keepPairs=4 递减到 2 即可回落到线以下，应保留最新 2 条，不触发 LLM 摘要。
        val messages = mutableListOf(
            PromptMessage("system", listOf("s")),
            PromptMessage("user", listOf("u")),
        )
        for (i in 1..5) {
            messages += assistantMsg("step $i", call("c$i"))
            messages += toolMsg("c$i", "r$i".repeat(1500))
        }
        fun <T> throwingProxy(clazz: Class<T>): T = java.lang.reflect.Proxy.newProxyInstance(
            clazz.classLoader,
            arrayOf(clazz),
        ) { _, method, _ -> error("不应触发 LLM 压缩调用：${clazz.simpleName}.${method.name}") } as T
        val compactor = ToolLoopCompactor(
            engine = com.mine.mio.core.domain.task.ContextCompressor(
                models = throwingProxy(com.mine.mio.core.domain.repository.ModelRepository::class.java),
                providers = throwingProxy(com.mine.mio.core.domain.repository.ProviderRepository::class.java),
                streams = throwingProxy(com.mine.mio.core.domain.repository.ChatStreamRepository::class.java),
            ),
            settingsRepo = throwingProxy(com.mine.mio.core.domain.repository.UserProfileRepository::class.java),
        )
        val out = compactor.shrinkIfNeeded(
            messages = messages,
            lastUsage = null,
            newResultChars = 0,
            toolDefsChars = 0,
            windowTokens = 4_000,
            assistant = com.mine.mio.core.model.Assistant(id = "a1", name = "A", avatar = ""),
            sessionConfig = com.mine.mio.core.model.SessionConfig(),
            chatModelId = "m1",
            round = 5,
        )
        val toolTexts = out.filter { it.role == "tool" }.map { it.texts.single() }
        // 前 3 条已被清成占位符，后 2 条仍保留原文（不会退回全清，也不会递增放回）
        assertEquals(ToolLoopCompactor.CLEARED_PLACEHOLDER, toolTexts[0])
        assertEquals(ToolLoopCompactor.CLEARED_PLACEHOLDER, toolTexts[1])
        assertEquals(ToolLoopCompactor.CLEARED_PLACEHOLDER, toolTexts[2])
        assertEquals("r4".repeat(1500), toolTexts[3])
        assertEquals("r5".repeat(1500), toolTexts[4])
    }
}