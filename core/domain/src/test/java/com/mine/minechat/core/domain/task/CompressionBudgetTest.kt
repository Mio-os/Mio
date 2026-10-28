package com.mine.minechat.core.domain.task

import com.mine.minechat.core.model.TokenUsage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [CompressionBudget] 契约测试（上下文压缩方案 §6 预算尺子）。
 *
 * 最要紧的一条：**口径是「发送窗口」不是「完整链」**——压缩不删老行，拿完整链估算会把已折叠的整段
 * 历史连同压缩前的 `promptTokens` 一起算进去，双向高估 ⇒ 滞回当场退化。
 */
class CompressionBudgetTest {

    /** 中文 ≈1 字 1 token；其余按 4 字符 1 token 向上取整（宁可多算）。 */
    @Test
    fun `中文按字计英文按四字符计`() {
        assertEquals(4, CompressionBudget.estimateTokens("你好世界"))
        assertEquals(2, CompressionBudget.estimateTokens("abcdefgh"))
        assertEquals(1, CompressionBudget.estimateTokens("abcd"))
        assertEquals(2, CompressionBudget.estimateTokens("abcde")) // 向上取整
        assertEquals(3, CompressionBudget.estimateTokens("你好abc"))
        assertEquals(0, CompressionBudget.estimateTokens(""))
    }

    /** 每条消息带固定开销（role 标记等），免得一堆极短消息被估成 0。 */
    @Test
    fun `每条消息含固定开销`() {
        val one = CompressionBudget.estimateTokens("你好") + CompressionBudget.PER_MESSAGE_OVERHEAD_TOKENS
        assertEquals(one, CompressionBudget.estimateMessagesTokens(listOf(user("u0", "你好"))))
        assertEquals(2 * one, CompressionBudget.estimateMessagesTokens(listOf(user("u0", "你好"), user("u1", "你好"))))
    }

    /** 工具调用的入参与结果计入估算（它们确实占 prompt 位置）。 */
    @Test
    fun `工具调用与结果计入估算`() {
        val big = toolDoneMsg("x0", result = "结".repeat(400))
        assertTrue(
            CompressionBudget.estimateMessagesTokens(listOf(big)) >= 400,
            "长工具结果必须计入（否则预算严重低估）",
        )
    }

    /** 没有上一轮 usage ⇒ 回落纯字符估算（窗口全量 + 本轮输入）。 */
    @Test
    fun `无锚点时按窗口字符估算`() {
        val chain = listOf(user("u0", "你好"), assistant("a1", "世界"))
        assertEquals(12, CompressionBudget.historyTokens(chain)) // (2+4) + (2+4)
        assertEquals(13, CompressionBudget.historyTokens(chain, pendingInput = "hi")) // + ceil(2/4) = 1
    }

    /** 有锚点 ⇒ 锚点真实 promptTokens + 锚点之后的增量 + 本轮输入。 */
    @Test
    fun `有锚点时锚点加增量加输入`() {
        val chain = listOf(user("u0", "你好"), assistant("a1", "世界", TokenUsage(promptTokens = 5000)), user("u2", "在吗"))
        assertEquals(5006, CompressionBudget.historyTokens(chain))
        assertEquals(5008, CompressionBudget.historyTokens(chain, pendingInput = "在吗"))
    }

    /**
     * ★ 2026-10-28 修：锚点必须取 `lastUsage`（末轮），**不是** `usage`（本次生成累计）。
     *
     * 事故形态（用户真机）：一次生成跑了 5 轮工具循环，每轮输入 2k ⇒ `usage.promptTokens` = 10000、
     * `lastUsage.promptTokens` = 2000。旧实现读 `usage` ⇒ 预算 = 10000，是真实上下文（2000）的 5 倍；
     * 而输入栏上下文环读 `lastUsage` 显示 2000 ⇒ 环说「才用两成」、压缩说「已经顶格」，两边对不上账。
     */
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
        // 锚点 = lastUsage.promptTokens = 2000 ⇒ 预算 2000（旧实现会给出 10000）
        assertEquals(2_000, CompressionBudget.historyTokens(chain))
    }

    /** 老库/网关不回报末轮 usage（`lastUsage == null`）⇒ 回落 `usage`，再没有就回落纯字符估算。 */
    @Test
    fun `无 lastUsage 时回落 usage`() {
        val chain = listOf(user("u0", "你好"), assistant("a1", "世界", usage = TokenUsage(promptTokens = 7_000)))
        assertEquals(7_000, CompressionBudget.historyTokens(chain))
    }

    /** 锚点优先取 `lastUsage`：即便 `usage` 更大也不得被它污染（同一条消息两个列都在场时的选列契约）。 */
    @Test
    fun `两列都在场时永远选末轮`() {
        val chain = listOf(
            assistant("a1", "甲", usage = TokenUsage(promptTokens = 9_999), lastUsage = TokenUsage(promptTokens = 111)),
            user("u2", "乙"),
        )
        // 111 + (1 字 + 4 固定开销) = 116
        assertEquals(116, CompressionBudget.historyTokens(chain))
    }

    /** ★ 压缩后：折叠缝之前的老行、以及落在缝之前的旧锚点，**都不进预算**。 */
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
}