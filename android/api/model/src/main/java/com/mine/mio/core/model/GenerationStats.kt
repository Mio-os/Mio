package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 一次生成的任务级统计：请求数 / 模型与工具耗时 / TTFT，供消息气泡统计栏展示
@Serializable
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
    val interrupted: Boolean = false,
    // 随消息分片元数据持久化，不参与任务用量合计或统计栏展示。
    val contextBudget: ReplyContextBudget? = null,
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
    // 当前轮流式期估算：每收到一个内容 delta 计 1（多数网关一 delta ≈ 一 token）；
    // 轮末真实 usage 回报后清零（[onUsage]），估算只存在于「真实值还没来」的窗口里
    private var roundDeltas = 0
    // 一轮请求是否在飞（statsLive 的模型用时活体段开关）
    private var roundActive = false

    // 一轮请求即将发出（重试也算），now = 本轮请求开始时刻
    fun onRoundStart(now: Long) {
        requestCount++
        roundStart = now
        roundHasFirstToken = false
        roundDeltas = 0
        roundActive = true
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
        roundActive = false
    }

    // 一次工具 dispatch 完成
    fun onToolRun(durationMs: Long) {
        toolTimeMs += durationMs
    }

    // 一轮的 usage 回报（provider 不回报 = 不调，保持 0）；真实值落地即顶掉本轮估算
    fun onUsage(usage: TokenUsage) {
        promptTokens += usage.promptTokens
        cachedTokens += usage.cachedTokens
        completionTokens += usage.completionTokens
        roundDeltas = 0
    }

    // 流式期收到一个内容 delta（Text/Thinking 各计一次）：当前轮输出 token 的实时估算
    fun onStreamDelta() {
        roundDeltas++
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

    // 流式期实时统计快照（UI 表盘用，不落库）：输出 = 已完轮真实值 + 当前轮 delta 估算
    fun usageLive() = TokenUsage(
        promptTokens = promptTokens,
        cachedTokens = cachedTokens,
        completionTokens = completionTokens + roundDeltas,
    )

    // 流式期实时统计快照：模型用时含在飞轮的活体段（now 由调用方给，纯函数可测）
    fun statsLive(now: Long) = GenerationStats(
        requestCount = requestCount,
        modelTimeMs = modelTimeMs + if (roundActive) (now - roundStart).coerceAtLeast(0L) else 0L,
        toolTimeMs = toolTimeMs,
        ttftSumMs = ttftSumMs,
        ttftCount = ttftCount,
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
        roundDeltas = 0
        roundActive = false
    }
}
