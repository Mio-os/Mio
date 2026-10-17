package com.mine.minechat.core.model

/**
 * 一次生成的任务级统计（`design/功能/统计栏改版/方案.md` §2 口径；消息气泡底部两块统计栏的数据源）。
 *
 * 只统计**本次 generate**（多轮工具循环的全程）：请求数 / 模型与工具耗时 / TTFT。token 三项求和
 * 不在此处——住既有 [TokenUsage] 语义升级列（见落库列）。
 */
data class GenerationStats(
    /** 实际发出的 HTTP 请求数（含溢出恢复重试那次）。 */
    val requestCount: Int = 0,
    /** Σ(每轮请求开始 → 流正常收完)，毫秒。 */
    val modelTimeMs: Long = 0L,
    /** Σ(每次工具 dispatch 时长)，毫秒。 */
    val toolTimeMs: Long = 0L,
    /** Σ(请求开始 → 本轮首内容 delta)，毫秒（与 [ttftCount] 配对求平均）。 */
    val ttftSumMs: Long = 0L,
    /** 出现过首 token 的轮数（失败/空轮不进 TTFT 分母，防平均被虚拉低）。 */
    val ttftCount: Int = 0,
)

/**
 * [GenerationStats] 的纯函数收集器（core:model 纯 Kotlin，JVM 可测）+ token 三项求和
 * （落库时写进既有 usage 列的「任务累计」语义——末轮快照旧语义 2026-10-17 退役）。
 *
 * 轮边界：[onRoundStart] 开一轮（requestCount +1、清本轮首 token 标记）；[onRoundEnd]
 * 收一轮（模型用时累加）。重复调 [onFirstToken] 同轮内幂等（首个才算 TTFT）。
 */
class GenerationStatsCollector {

    private var requestCount = 0
    private var modelTimeMs = 0L
    private var toolTimeMs = 0L
    private var ttftSumMs = 0L
    private var ttftCount = 0
    private var roundStart = 0L
    private var roundHasFirstToken = false
    private var promptTokens = 0
    private var cachedTokens = 0
    private var completionTokens = 0

    /** 一轮请求即将发出（重试那次也算——它是一次真实 HTTP 请求）。[now] = 本轮请求开始时刻。 */
    fun onRoundStart(now: Long) {
        requestCount++
        roundStart = now
        roundHasFirstToken = false
    }

    /** 本轮收到首个内容 delta（同轮幂等；时机 = ChatGenerationRunner.markStreamStarted）。 */
    fun onFirstToken(now: Long) {
        if (roundHasFirstToken) return
        roundHasFirstToken = true
        ttftSumMs += now - roundStart
        ttftCount++
    }

    /** 本轮流正常收完（[now] = collect 返回时刻；失败轮不算模型用时——异常路径另有处置）。 */
    fun onRoundEnd(now: Long) {
        modelTimeMs += now - roundStart
    }

    /** 一次工具 dispatch 完成（[durationMs] = dispatch 前后毫秒差）。 */
    fun onToolRun(durationMs: Long) {
        toolTimeMs += durationMs
    }

    /** 一轮的 usage 回报（provider 不回报 = 不调，求和保持 0——显示侧按用户拍板显示 0 不留白）。 */
    fun onUsage(usage: TokenUsage) {
        promptTokens += usage.promptTokens
        cachedTokens += usage.cachedTokens
        completionTokens += usage.completionTokens
    }

    /** 计时/请求统计快照（persist 落库用）。 */
    fun stats() = GenerationStats(
        requestCount = requestCount,
        modelTimeMs = modelTimeMs,
        toolTimeMs = toolTimeMs,
        ttftSumMs = ttftSumMs,
        ttftCount = ttftCount,
    )

    /** token 三项求和快照（写进 usage 列的「任务累计」语义）。 */
    fun usage() = TokenUsage(
        promptTokens = promptTokens,
        cachedTokens = cachedTokens,
        completionTokens = completionTokens,
    )
}
