package com.mine.mio.core.domain.prompt.regex

import com.mine.mio.core.model.RegexScript
import java.util.concurrent.ConcurrentHashMap

// 单次 RegexEngine.run 的运行预算：正则一旦进入 find 不可中断，故护栏落在脚本粒度之间，
// 超预算即降级 + 记名；默认 null 不传 = 行为不变，仅显示通道传 Display（提示词通道不降级）。
data class RegexRunBudget(
    // 单次 run 的累计耗时上限（毫秒）；超出后不再跑后续脚本
    val maxTotalMs: Long = 400,
    // 单条脚本耗时上限（毫秒）；超出 → 记降级 + 脚本进慢名单
    val maxScriptMs: Long = 200,
    // 累计文本长度上限（字符）；超出 → 整条链停止
    val maxInputChars: Int = 256 * 1024,
    // 单条脚本替换产物长度上限（字符）；超出 → 该条作废
    val maxOutputChars: Int = 256 * 1024,
) {
    companion object {
        // 显示通道现行预算（唯一调用方：DisplayRegexTransformer）
        val Display = RegexRunBudget()
    }
}

// 降级原因：输入超长（D6）
internal const val WHY_BUDGET_INPUT = "降级：输入超长"

// 降级原因：累计耗时超预算
internal const val WHY_BUDGET_TOTAL = "降级：总耗时超预算"

// 降级原因：命中慢脚本名单（本会话前次已判慢）
internal const val WHY_BUDGET_SLOW = "降级：慢脚本跳过"

// 降级原因：替换产物过大（该条作废，后续继续）
internal const val WHY_BUDGET_OUTPUT = "降级：产物过大"

// 慢脚本名单：超单条预算的脚本记名，之后显示通道直接跳过（提示词通道不查此名单）。
// 键 = 脚本名 + findRegex；生命周期设备级（install 装钩后跨进程同名单），不注入则进程级。
internal object SlowScriptRegistry {

    private val keys = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var saver: ((Set<String>) -> Unit)? = null

    fun keyOf(script: RegexScript): String = script.name + '\u0000' + script.findRegex

    fun isSlow(key: String): Boolean = key in keys

    fun mark(key: String) {
        keys += key
        saver?.invoke(keys)
    }

    // 名单规模（可观测/测试用）
    fun size(): Int = keys.size

    // 装配期装钩 + 载入持久名单（进程内一次）
    fun install(loaded: Set<String>, saver: ((Set<String>) -> Unit)?) {
        keys.addAll(loaded)
        this.saver = saver
    }

    fun clearForTest() {
        keys.clear()
        saver = null
    }
}

// RegexRunBudget 的守门器：把预算检查点收在一处，RegexEngine.run 只调三个方法。
internal class RegexBudgetGate(private val budget: RegexRunBudget) {

    private val startedAt = System.nanoTime()

    // 本次 run 是否发生降级（供上层可观测）
    var degraded = false
        private set

    // 进某条脚本前的检查：非 null = 立即停止并返回该原因
    fun stopReason(current: String, script: RegexScript): String? {
        if (current.length > budget.maxInputChars) return fail(WHY_BUDGET_INPUT)
        if (elapsedMs() > budget.maxTotalMs) return fail(WHY_BUDGET_TOTAL)
        if (SlowScriptRegistry.isSlow(SlowScriptRegistry.keyOf(script))) return fail(WHY_BUDGET_SLOW)
        return null
    }

    fun markOutputDegraded() {
        degraded = true
    }

    // 产物过大闸门：true = 该条脚本作废，主循环 continue 下一条
    fun outputTooLarge(after: String): Boolean {
        val over = after.length > budget.maxOutputChars
        if (over) degraded = true
        return over
    }

    // 单条脚本收尾：超单条预算 → 标降级 + 记慢名单
    fun onScriptDone(script: RegexScript, startNanos: Long) {
        if ((System.nanoTime() - startNanos) / 1_000_000 > budget.maxScriptMs) {
            degraded = true
            SlowScriptRegistry.mark(SlowScriptRegistry.keyOf(script))
        }
    }

    private fun fail(why: String): String {
        degraded = true
        return why
    }

    private fun elapsedMs(): Long = (System.nanoTime() - startedAt) / 1_000_000
}