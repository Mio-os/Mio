package com.mine.minechat.core.model

// 一次生成的任务级统计：请求数 / 模型与工具耗时 / TTFT，供消息气泡统计栏展示
data class GenerationStats(
    // 实际发出的 HTTP 请求数（含重试）
    val requestCount: Int = 0,
    // Σ(每轮请求开始 → 流正常收完)，毫秒
    val modelTimeMs: Long = 0L,
    // Σ(每次工具 dispatch 时长)，毫秒
    val toolTimeMs: Long = 0L,
    // Σ(请求开始 → 本轮首内容 delta)，毫秒，与 ttftCount 配对求平均
    val ttftSumMs: Long = 0L,
    // 出现过首 token 的轮数（失败/空轮不进 TTFT 分母）
    val ttftCount: Int = 0,
)

// GenerationStats 的纯函数收集器，另做 token 三项求和落库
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

    // 一轮请求即将发出（重试也算），now = 本轮请求开始时刻
    fun onRoundStart(now: Long) {
        requestCount++
        roundStart = now
        roundHasFirstToken = false
    }

    // 本轮收到首个内容 delta（同轮幂等，首个才算 TTFT）
    fun onFirstToken(now: Long) {
        if (roundHasFirstToken) return
        roundHasFirstToken = true
        ttftSumMs += now - roundStart
        ttftCount++
    }

    // 本轮流正常收完；失败轮不算模型用时
    fun onRoundEnd(now: Long) {
        modelTimeMs += now - roundStart
    }

    // 一次工具 dispatch 完成
    fun onToolRun(durationMs: Long) {
        toolTimeMs += durationMs
    }

    // 一轮的 usage 回报（provider 不回报 = 不调，保持 0）
    fun onUsage(usage: TokenUsage) {
        promptTokens += usage.promptTokens
        cachedTokens += usage.cachedTokens
        completionTokens += usage.completionTokens
    }

    // 计时/请求统计快照（落库用）
    fun stats() = GenerationStats(
        requestCount = requestCount,
        modelTimeMs = modelTimeMs,
        toolTimeMs = toolTimeMs,
        ttftSumMs = ttftSumMs,
        ttftCount = ttftCount,
    )

    // token 三项求和快照（「任务累计」语义）
    fun usage() = TokenUsage(
        promptTokens = promptTokens,
        cachedTokens = cachedTokens,
        completionTokens = completionTokens,
    )

    // 段复位（轮内插话步边界用）：全部归零，新段从零累积
    fun reset() {
        requestCount = 0
        modelTimeMs = 0L
        toolTimeMs = 0L
        ttftSumMs = 0L
        ttftCount = 0
        roundStart = 0L
        roundHasFirstToken = false
        promptTokens = 0
        cachedTokens = 0
        completionTokens = 0
    }
}
