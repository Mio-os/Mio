package com.mine.minechat.core.domain.task

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.COMPRESS_RATIO_MIN
import kotlin.test.assertIs

// CompressionPlanner 契约测试的共用夹具与口径说明（消费方 = CompressionPlannerTest / CompressionPlannerBoundaryTest）。
// 尺子取整数便于心算：window = 10_000、每条消息 100 token ⇒ 保留 10% = 1000、触发 75% = 7500。
internal const val TEST_WINDOW = 10_000

// 基准链每条消息的 token 量（正文 = 本值 − 4 的汉字）。
internal const val PER_MESSAGE = 100

// 对齐用例的大消息 token 量：折叠区够厚才过得了手动档门禁 ④。
internal const val BIG_TOKENS = 300

internal fun plannerConfig(
    modelId: String = TEST_MODEL_ID,
    window: Int = TEST_WINDOW,
    triggerPercent: Int = 0,
    keepPercent: Int = 10,
    ratio: Int = DEFAULT_TEST_RATIO,
) = CompressConfig(
    modelId = modelId,
    windowTokens = window,
    triggerPercent = triggerPercent,
    keepPercent = keepPercent,
    ratio = ratio,
)

// 判定必须给出计划（拿不到计划 = 用例自己写错了场景）。
internal fun plannerPlan(
    chain: List<ChatMessage>,
    config: CompressConfig,
    budget: Int,
    trigger: Trigger = Trigger.Manual,
) = assertIs<Decision.Compress>(CompressionPlanner.decide(chain, config, trigger, budget)).plan

// 判定必须「不动手」，返回理由。
internal fun plannerSkip(
    chain: List<ChatMessage>,
    config: CompressConfig,
    trigger: Trigger = Trigger.Auto,
    budget: Int = 0,
): SkipReason = assertIs<Decision.Skip>(CompressionPlanner.decide(chain, config, trigger, budget)).reason

// 每条 perMessage token 的链（正文 = 该值 − 4 固定开销），交替 user/assistant。
internal fun chainOf(count: Int, from: Int = 0, perMessage: Int = PER_MESSAGE): List<ChatMessage> =
    (from until from + count).map { i ->
        val text = "啊".repeat(perMessage - CompressionBudget.PER_MESSAGE_OVERHEAD_TOKENS)
        if (i % 2 == 0) user("u$i", text) else assistant("a$i", text)
    }

// BIG_TOKENS 量级的 user 消息：对齐用例靠「折叠区够厚」过手动档门禁 ④。
internal fun bigUser(id: String) =
    user(id, "啊".repeat(BIG_TOKENS - CompressionBudget.PER_MESSAGE_OVERHEAD_TOKENS))

// BIG_TOKENS 量级的 assistant 消息。
internal fun bigAssistant(id: String) =
    assistant(id, "哦".repeat(BIG_TOKENS - CompressionBudget.PER_MESSAGE_OVERHEAD_TOKENS))

// 链尾 count 条自己的估算和 = 恰好保留这 count 条的 token 预算。
internal fun keepBudgetFor(chain: List<ChatMessage>, count: Int): Int =
    CompressionBudget.estimateMessagesTokens(chain.takeLast(count))

// 按「保留链尾 count 条」造配置；保留比例分母是实际上下文 budget，据此反解百分比。
// count × 每条 token 须能被 budget 整除，否则取整会让边界落到相邻一条。
internal fun cfgKeeping(
    chain: List<ChatMessage>,
    count: Int,
    budget: Int,
    triggerPercent: Int = 0,
    ratio: Int = COMPRESS_RATIO_MAX_FOR_TESTS,
): CompressConfig {
    val keepBudget = keepBudgetFor(chain, count)
    val percent = (keepBudget * 100 + budget - 1) / budget   // 向上取整，宁多勿少
    return plannerConfig(
        // 窗口取 budget 的 100 倍 ⇒ 触发线恒远高于 budget，边界用例不被触发门禁干扰
        window = budget * 100,
        triggerPercent = triggerPercent,
        keepPercent = percent.coerceIn(1, 90),
        ratio = ratio,
    )
}

// 用例默认压缩比（100 = 摘要最小，便于短链过门禁 ④）。
internal const val COMPRESS_RATIO_MAX_FOR_TESTS = 100

// 判定用例的压缩比缺省（30:1 = 出厂档）。
internal const val DEFAULT_TEST_RATIO = 30