package com.mine.mio.core.domain.task

import com.mine.mio.core.domain.attachment.filekind.DocumentPromptText
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ReplyContextBudget
import com.mine.mio.core.model.TokenUsage
import java.io.File
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// CompressionBudget 契约测试（上下文压缩预算尺子）。
// 口径是「发送窗口」不是「完整链」：拿完整链估算会双向高估、滞回退化。
class CompressionBudgetTest {

    // 中文 ≈1 字 1 token；其余按 4 字符 1 token 向上取整。
    @Test
    fun `中文按字计英文按四字符计`() {
        assertEquals(4, CompressionBudget.estimateTokens("你好世界"))
        assertEquals(2, CompressionBudget.estimateTokens("abcdefgh"))
        assertEquals(1, CompressionBudget.estimateTokens("abcd"))
        assertEquals(2, CompressionBudget.estimateTokens("abcde")) // 向上取整
        assertEquals(3, CompressionBudget.estimateTokens("你好abc"))
        assertEquals(0, CompressionBudget.estimateTokens(""))
    }

    // 每条消息带固定开销（role 标记等），免得极短消息被估成 0。
    @Test
    fun `每条消息含固定开销`() {
        val one = CompressionBudget.estimateTokens("你好") + CompressionBudget.PER_MESSAGE_OVERHEAD_TOKENS
        assertEquals(one, CompressionBudget.estimateMessagesTokens(listOf(user("u0", "你好"))))
        assertEquals(2 * one, CompressionBudget.estimateMessagesTokens(listOf(user("u0", "你好"), user("u1", "你好"))))
    }

    // 工具调用的入参与结果计入估算（它们确实占 prompt 位置）。
    @Test
    fun `工具调用与结果计入估算`() {
        val big = toolDoneMsg("x0", result = "结".repeat(400))
        assertTrue(
            CompressionBudget.estimateMessagesTokens(listOf(big)) >= 400,
            "长工具结果必须计入（否则预算严重低估）",
        )
    }

    // 思考原文计入估算（2026-12-07 修正）：思考回传开着时思考全量进请求（真机实测 473K ≈ 含思考估算 459K），
    // 不计会把整窗估小 ~1/3，保留边界与门禁系统性失准。
    @Test
    fun `思考原文按全量计额`() {
        val msg = ChatMessage(
            "m", ChatRole.Assistant,
            listOf(ChatMessagePart.Thinking("想".repeat(100), 1L, 2L), ChatMessagePart.Text("答")),
        )
        assertEquals(100 + 1 + 4, CompressionBudget.estimateMessagesTokens(listOf(msg)))
    }

    // 视图口径（无锚点）：清理/折叠改写链后锚点（改写前实测）失效，重测必须不被锚点毒化。
    @Test
    fun `窗口视图估算不参与锚点`() {
        val anchored = ChatMessage(
            "a1", ChatRole.Assistant, listOf(ChatMessagePart.Text("哦".repeat(96))),
            stats = GenerationStats(contextBudget = ReplyContextBudget(150_000, 50, 0)),
        )
        val chain = listOf(user("u0", "啊".repeat(96)), anchored)
        // 锚点口径 = 实测 150K+；视图口径 = 两条纯估算 ≈ 200
        assertEquals(200, CompressionBudget.windowEstimateTokens(chain))
        assertTrue(CompressionBudget.historyTokens(chain) > 100_000, "锚点口径应如实反映实测")
    }

    // 没有上一轮 usage ⇒ 回落纯字符估算（窗口全量 + 本轮输入）。
    @Test
    fun `无锚点时按窗口字符估算`() {
        val chain = listOf(user("u0", "你好"), assistant("a1", "世界"))
        assertEquals(12, CompressionBudget.historyTokens(chain)) // (2+4) + (2+4)
        assertEquals(13, CompressionBudget.historyTokens(chain, pendingInput = "hi")) // + ceil(2/4) = 1
    }

    // 有锚点 ⇒ 锚点真实 promptTokens + 锚点自身输出 + 锚点之后的增量 + 本轮输入。
    @Test
    fun `有锚点时锚点加输出加增量加输入`() {
        val chain = listOf(
            user("u0", "你好"),
            assistant("a1", "世界", TokenUsage(promptTokens = 5000, completionTokens = 200)),
            user("u2", "在吗"),
        )
        assertEquals(5206, CompressionBudget.historyTokens(chain))
        assertEquals(5208, CompressionBudget.historyTokens(chain, pendingInput = "在吗"))
    }

    // 锚点必须取末轮 lastUsage（含其 completionTokens），不是本次生成累计的 usage。
    @Test
    fun `锚点取末轮 lastUsage 而不是累计 usage`() {
        val chain = listOf(
            user("u0", "你好"),
            assistant(
                "a1",
                "世界",
                usage = TokenUsage(promptTokens = 10_000, completionTokens = 2_500), // 5 轮工具累计
                lastUsage = TokenUsage(promptTokens = 2_000, completionTokens = 500), // 末轮真实值
            ),
        )
        // 锚点 = lastUsage.promptTokens + lastUsage.completionTokens = 2500（旧累计为 12500）
        assertEquals(2_500, CompressionBudget.historyTokens(chain))
    }

    // 无 lastUsage（老库/网关）⇒ 回落 usage；completionTokens 缺失时按正文补估不漏算上轮输出。
    @Test
    fun `无 lastUsage 时回落 usage 并补估输出`() {
        val chain = listOf(user("u0", "你好"), assistant("a1", "世界", usage = TokenUsage(promptTokens = 7_000)))
        assertEquals(7_002, CompressionBudget.historyTokens(chain))
    }

    // 锚点优先取 lastUsage：即便 usage 更大也不得被它污染。
    @Test
    fun `两列都在场时永远选末轮`() {
        val chain = listOf(
            assistant("a1", "甲", usage = TokenUsage(promptTokens = 9_999), lastUsage = TokenUsage(promptTokens = 111)),
            user("u2", "乙"),
        )
        // 111 + 1（"甲"补估）+ (1 字 + 4 固定开销) = 117
        assertEquals(117, CompressionBudget.historyTokens(chain))
    }

    // 压缩后：折叠缝之前的老行与旧锚点都不进预算。
    @Test
    fun `压缩后老行与旧锚点不进预算`() {
        val chain = listOf(
            user("u0", "很长很长的老消息".repeat(50)),
            assistant("a1", "老回复", TokenUsage(promptTokens = 9000)),
            user("u2", "继续"),
            assistant("a3", "好"),
            summaryMsg("s4", "摘要", "u0", "a3"),
            user("u5", "你好"),
        )
        // 窗口 = [s4, u5] → 无锚点 → (2+4) + (2+4) = 12；9000 那个锚点属于缝之前，不得参与
        assertEquals(12, CompressionBudget.historyTokens(chain))
    }

    // ---- 附件计额（2026-11-13 归一化后 Document 不再零计）----

    private fun docMsg(url: String, fileName: String) =
        ChatMessage("m", ChatRole.User, listOf(ChatMessagePart.Document(url, fileName)))

    // Text 型按 min(文件大小, 内联帽)/3 字节粗估：300B 文本 ≈ 100 token + 4 固定开销。
    @Test
    fun `文本附件按大小粗估计额`() {
        val f = File.createTempFile("doc", ".txt")
        try {
            f.writeText("x".repeat(300))
            assertEquals(104, CompressionBudget.estimateMessagesTokens(listOf(docMsg("file://" + f.absolutePath, "a.txt"))))
        } finally {
            f.delete()
        }
    }

    // 视频等二进制附件在 prompt 里只是一行占位符，按定值计（不再零计——否则预算永远漏掉附件行）。
    @Test
    fun `视频附件按占位符定值计额`() {
        assertEquals(36, CompressionBudget.estimateMessagesTokens(listOf(docMsg("file:///no/such/v.mp4", "v.mp4"))))
    }

    // 文本附件但文件缺失/非本地：按占位符定值计。
    @Test
    fun `文本附件文件缺失按占位符计额`() {
        assertEquals(36, CompressionBudget.estimateMessagesTokens(listOf(docMsg("file:///no/such/a.txt", "a.txt"))))
        assertEquals(36, CompressionBudget.estimateMessagesTokens(listOf(docMsg("https://example.com/a.txt", "a.txt"))))
    }

    // 超帽文本附件按内联帽封顶计额（内联产物最长就这么多）。
    @Test
    fun `超帽文本附件按内联帽封顶`() {
        val f = File.createTempFile("big", ".txt")
        try {
            f.writeText("x".repeat(300 * 1024))
            val expected = 4 + DocumentPromptText.INLINE_CAP_BYTES / 3
            assertEquals(expected, CompressionBudget.estimateMessagesTokens(listOf(docMsg("file://" + f.absolutePath, "big.txt"))))
        } finally {
            f.delete()
        }
    }

    @Test
    fun `摘要行晚于保留段旧回复时间时旧锚点失效并立即改用压后实时估算`() {
        val chain = listOf(
            user("u0", "老消息").copy(createdAt = 1_000L),
            ChatMessage(
                id = "s1",
                role = ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Summary("摘要", "u0", "u0", createdAt = 5_000L)),
                createdAt = 5_000L,
            ),
            // 保留段里的旧回复完成于 2_000L（早于摘要生成时间 5_000L），其 110K 实测账单是压缩前的过时账单
            ChatMessage(
                id = "a1",
                role = ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Text("保留正文")),
                lastUsage = TokenUsage(promptTokens = 110_000, completionTokens = 2_000),
                createdAt = 2_000L,
                finishedAt = 2_000L,
            ),
        )
        // 摘要(2+4) + 保留正文(4+4) = 14，绝不得沿用压缩前的 112_000
        assertEquals(14, CompressionBudget.historyTokens(chain))

        // 下一轮新回复完成于 6_000L（晚于摘要 5_000L），恢复使用最新实测锚点
        val afterNextTurn = chain + ChatMessage(
            id = "a2",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Text("新回复")),
            lastUsage = TokenUsage(promptTokens = 1_200, completionTokens = 300),
            createdAt = 6_000L,
            finishedAt = 6_000L,
        )
        assertEquals(1_500, CompressionBudget.historyTokens(afterNextTurn))
    }

    @Test
    fun `NativeState 不计入压缩预算且绝不泄露到压缩历史文本`() {
        val hugeNative = ChatMessagePart.NativeState(
            protocol = "claude",
            originProviderId = "p1",
            originModelId = "claude-sonnet-4-6",
            payload = buildJsonObject {
                put("secret", "NATIVE_SECRET_NEVER_LEAK_" + "X".repeat(20_000))
            },
            blockOrder = listOf("native", "text"),
        )
        val plain = ChatMessage(id = "a1", role = ChatRole.Assistant, parts = listOf(ChatMessagePart.Text("你好")))
        val withNative = plain.copy(parts = listOf(ChatMessagePart.Text("你好"), hugeNative))

        assertEquals(0, CompressionBudget.replayTokens(listOf(hugeNative)))
        assertEquals(CompressionBudget.replayTokens(plain.parts), CompressionBudget.replayTokens(withNative.parts))
        assertEquals(
            CompressionBudget.estimateMessagesTokens(listOf(plain)),
            CompressionBudget.estimateMessagesTokens(listOf(withNative)),
        )
        val rendered = renderHistory(listOf(withNative))
        assertEquals("[Assistant]: 你好", rendered)
        assertFalse(rendered.contains("NATIVE_SECRET_NEVER_LEAK"))
    }
}