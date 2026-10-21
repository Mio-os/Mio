package com.mine.minechat.core.domain.task

import com.mine.minechat.core.domain.prompt.macro.MacroContext
import com.mine.minechat.core.domain.repository.ChatStreamRepository
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatStreamEvent
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/**
 * [ContextCompressor] 契约测试（上下文压缩方案 §7 三条红线 / §7.1 占位符 / §7.2 分块并行）。
 *
 * 全程假仓储、不碰 Android（阶段 3 验收口径）。重点钉四条：
 * ① 请求体是自建的两消息形态、占位符不漏给模型；② 分块**顺序**稳定；③ 并发**有上限**；④ 失败不留半截。
 */
class ContextCompressorTest {

    private val macro = MacroContext(user = "我", char = "她")

    private fun compressor(
        streams: ChatStreamRepository,
        models: List<ModelInfo> = listOf(testModel()),
        providers: List<Provider> = listOf(testProvider()),
        timeoutMs: Long = TaskDefinitions.COMPRESS_TIMEOUT_MS,
        concurrency: Int = TaskDefinitions.COMPRESS_CONCURRENCY,
    ) = ContextCompressor(FakeModelRepository(models), FakeProviderRepository(providers), streams, timeoutMs, concurrency)

    private fun plan(
        folded: List<ChatMessage>,
        modelId: String = TEST_MODEL_ID,
        targetTokens: Int = TaskDefinitions.SUMMARY_TARGET_TOKENS,
    ) = FoldPlan(folded, folded.first().id, folded.last().id, emptyList(), modelId, targetTokens)

    /** 请求体形态（§7 红线 2）+ 占位符（§7.1）一次性钉死。 */
    @Test
    fun `自建请求体与占位符替换`() = runBlocking {
        val repo = FakeStreamRepository()
        val folded = shortChain(2)
        val out = compressor(repo).compress(plan(folded), macro, "zh-CN")

        assertIs<CompressionOutcome.Success>(out)
        assertEquals("摘要", out.content)
        assertEquals(1, out.chunkCount)
        val request = repo.requests.single()
        assertEquals(TEST_WIRE_ID, request.modelId)             // 红线：请求体用 wire 名，不是库主键
        assertTrue(request.tools.isEmpty())                     // 红线：不带任何工具
        assertEquals(listOf("system", "user"), request.messages.map { it.role })
        assertEquals(renderHistory(folded), request.messages[1].texts.single())

        val system = request.messages[0].texts.single()
        assertTrue(system.contains("1000"), "{{target_tokens}} 应替换成单块目标")
        assertTrue(system.contains("zh-CN"), "{{locale}} 应替换成系统语言")
        assertTrue(system.contains("我") && system.contains("她"), "{{user}}/{{char}} 应被宏引擎展开")
        assertFalse(system.contains("{{"), "占位符不得原样漏给模型")
    }

    /** 模板里**不得**出现 `{{history}}` 字面量（待折叠文本是那条 user 消息，见模板 KDoc）。 */
    @Test
    fun `模板不含history占位符`() {
        assertFalse(TaskDefinitions.COMPRESS_PROMPT_TEMPLATE.contains("{{history}}"))
    }

    /** 多块 ⇒ 追加一次融合调用（T3）：各块摘要按块序进融合 user 消息，终稿 = 融合输出。 */
    @Test
    fun `多块压缩经融合收口`() = runBlocking {
        val repo = FakeStreamRepository { request, _ ->
            val isFusion = request.messages[0].texts.single().contains("融合器")
            if (isFusion) {
                assertTrue(request.messages[1].texts.single().contains("【分块 1】"))
                assertTrue(request.messages[1].texts.single().contains("【分块 4】"))
                listOf(ChatStreamEvent.TextDelta("融合摘要"), ChatStreamEvent.Done())
            } else {
                listOf(ChatStreamEvent.TextDelta(request.messages[1].texts.single()), ChatStreamEvent.Done())
            }
        }
        val folded = shortChain(600)
        val out = compressor(repo).compress(plan(folded), macro, "zh-CN")

        assertIs<CompressionOutcome.Success>(out)
        assertEquals(4, out.chunkCount)
        assertEquals("融合摘要", out.content)
        assertEquals(5, repo.requests.size) // 4 块 + 1 融合
        assertTrue(repo.requests.last().messages[0].texts.single().contains("融合器"))
    }

    /** 单块路径零增量：不追加融合请求（T3 的「单块零成本」承诺）。 */
    @Test
    fun `单块不触发融合`() = runBlocking {
        val repo = FakeStreamRepository()
        val out = compressor(repo).compress(plan(shortChain(2)), macro, "zh-CN")

        assertIs<CompressionOutcome.Success>(out)
        assertEquals(1, repo.requests.size)
        assertFalse(repo.requests.single().messages[0].texts.single().contains("融合器"))
    }

    /** 融合失败 ⇒ 整体失败（不留半截；与「部分失败即整体失败」同口径）。 */
    @Test
    fun `融合失败即整体失败`() = runBlocking {
        val repo = FakeStreamRepository { request, _ ->
            val isFusion = request.messages[0].texts.single().contains("融合器")
            if (isFusion) listOf(ChatStreamEvent.Failed("融合上游 500"))
            else listOf(ChatStreamEvent.TextDelta("块摘要"), ChatStreamEvent.Done())
        }
        val out = compressor(repo).compress(plan(shortChain(600)), macro, "zh-CN")

        val failed = assertIs<CompressionOutcome.Failed>(out)
        assertTrue(failed.reason.contains("融合上游 500"), "失败原因应透传：${failed.reason}")
    }

    /** 融合模板含六要素与关键事实条款（T3 拍板形态）。 */
    @Test
    fun `融合模板含六要素`() {
        val t = TaskDefinitions.FUSION_PROMPT_TEMPLATE
        assertTrue("进展" in t && "决策" in t)
        assertTrue("待办" in t)
        assertTrue("关键数据" in t)
        assertTrue("去重" in t)
        assertFalse(t.contains("{{history}}"))
    }

    /** 并发**有上限**（§7.2 ⚠：参照实现没限，我们限死）——峰值恰好等于配置值。 */
    @Test
    fun `并发受上限约束`() = runBlocking {
        val probe = ConcurrencyProbeRepository(delayMs = 20)
        val out = compressor(probe, concurrency = 2).compress(plan(shortChain(2048)), macro, "zh-CN")

        assertIs<CompressionOutcome.Success>(out)
        assertEquals(8, out.chunkCount)
        assertEquals(9, probe.count.get()) // 8 块 + 1 融合
        assertEquals(2, probe.peak.get(), "同时在飞的请求数必须被 Semaphore 压住")
    }

    /** 任一块失败 ⇒ 整体失败，**不留半截文本**（§7.2：失败降级放行的前提是不留脏数据）。 */
    @Test
    fun `部分失败即整体失败`() = runBlocking {
        val repo = FakeStreamRepository { _, nth ->
            if (nth == 2) listOf(ChatStreamEvent.Failed("上游 500"))
            else listOf(ChatStreamEvent.TextDelta("半截"), ChatStreamEvent.Done())
        }
        val out = compressor(repo).compress(plan(shortChain(600)), macro, "zh-CN")

        val failed = assertIs<CompressionOutcome.Failed>(out)
        assertTrue(failed.reason.contains("上游 500"), "失败原因应透传上游：${failed.reason}")
    }

    /** 整体超时（§5.1 的 60s 指的是这次压缩的墙钟时间，不是每块）⇒ 失败降级。 */
    @Test
    fun `超时即失败降级`() = runBlocking {
        val repo = FakeStreamRepository { _, _ ->
            delay(2_000)
            listOf(ChatStreamEvent.TextDelta("太慢了"), ChatStreamEvent.Done())
        }
        val out = compressor(repo, timeoutMs = 50).compress(plan(shortChain(2)), macro, "zh-CN")

        val failed = assertIs<CompressionOutcome.Failed>(out)
        assertTrue(failed.reason.contains("超时"), "应报超时而非静默：${failed.reason}")
    }

    /** 红线 3：与主生成状态机隔离——思考流不进摘要（否则摘要会把推理过程写进去）。 */
    @Test
    fun `只收正文忽略思考流`() = runBlocking {
        val repo = FakeStreamRepository { _, _ ->
            listOf(
                ChatStreamEvent.ThinkingDelta("内心戏"),
                ChatStreamEvent.ToolCallStart("web_search"),
                ChatStreamEvent.TextDelta("正文"),
                ChatStreamEvent.Done(),
            )
        }
        val out = compressor(repo).compress(plan(shortChain(2)), macro, "zh-CN")

        assertIs<CompressionOutcome.Success>(out)
        assertEquals("正文", out.content)
    }

    /** 模型 / 提供商不在库（刚被删）⇒ 明确失败，不静默改走别的模型。 */
    @Test
    fun `模型或提供商缺失即失败`() = runBlocking {
        val repo = FakeStreamRepository()
        val missingModel = compressor(repo, models = emptyList()).compress(plan(shortChain(2)), macro, "zh-CN")
        assertIs<CompressionOutcome.Failed>(missingModel)

        val missingProvider = compressor(repo, providers = emptyList()).compress(plan(shortChain(2)), macro, "zh-CN")
        assertIs<CompressionOutcome.Failed>(missingProvider)
    }

    /** 空产出按失败处理：落一条空白摘要行比不落更糟。 */
    @Test
    fun `空白产出即失败`() = runBlocking {
        val repo = FakeStreamRepository { _, _ -> listOf(ChatStreamEvent.TextDelta("  \n "), ChatStreamEvent.Done()) }
        assertIs<CompressionOutcome.Failed>(compressor(repo).compress(plan(shortChain(2)), macro, "zh-CN"))
    }

    /** 空折叠区（不该发生：门禁 ① 已拦）也不发请求。 */
    @Test
    fun `空折叠区不发请求`() = runBlocking {
        val repo = FakeStreamRepository()
        val out = compressor(repo).compress(
            FoldPlan(emptyList(), "", "", emptyList(), TEST_MODEL_ID, TaskDefinitions.SUMMARY_TARGET_TOKENS),
            macro,
            "zh-CN",
        )
        assertIs<CompressionOutcome.Failed>(out)
        assertTrue(repo.requests.isEmpty())
    }

    /**
     * 助手级配置的目标 token **真的进占位符**（2026-09-28 由内置固定 1000 改为可配）。
     * 钉的是「引擎读 [FoldPlan.targetTokens]，不再读代码常量」——否则 UI 上改了数字而 prompt 里仍是 1000，
     * 用户看不到任何异常（模型只是摘要得比要求长），属于最难自查的一类静默失效。
     */
    @Test
    fun `计划里的目标token进占位符`() = runBlocking {
        val repo = FakeStreamRepository()
        val out = compressor(repo).compress(plan(shortChain(2), targetTokens = 3000), macro, "zh-CN")

        assertIs<CompressionOutcome.Success>(out)
        val system = repo.requests.single().messages[0].texts.single()
        assertTrue(system.contains("3000"), "{{target_tokens}} 应替换成计划里配置的值")
        assertFalse(system.contains("1000"), "不得残留出厂缺省值")
    }

    /** 待折叠文本的形态（它**就是**落进 prompt 的文本）：摘要正文计入、空正文保留、工具 part 不进文本。 */
    @Test
    fun `待折叠文本渲染形态`() {
        assertEquals("[User]: 你好\n\n[Assistant]: 世界", renderHistory(listOf(user("u0", "你好"), assistant("a1", "世界"))))
        assertEquals("[Assistant]: 摘要文本", renderHistory(listOf(summaryMsg("s0", "摘要文本", "a", "b"))))
        assertEquals("[Assistant]: ", renderHistory(listOf(toolCallMsg("x0"))))
    }
}