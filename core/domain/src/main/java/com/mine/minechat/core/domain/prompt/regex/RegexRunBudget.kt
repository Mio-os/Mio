package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexScript
import java.util.concurrent.ConcurrentHashMap

/**
 * 单次 [RegexEngine.run] 的运行预算（2026-10-08 显示换肤通道 v2 · D2/D3/D6；
 * 设计权威源 = design/功能/显示换肤通道v2/方案.md §3.3）。
 *
 * **为什么预算只能落在脚本粒度之间**：Java/ICU 正则一旦进入 `Matcher.find` 就不可中断
 * （无 timeout API 可掐），所以护栏唯一可能的落点 = 「上一条跑完、下一条还没开始」。
 * 单条病态正则（嵌套量词回溯）仍能在两个检查点之间烧完 ⇒ 必须同时有：
 *  - [maxInputChars]：**累计**文本闸（超长直接停链，最坏 = 退化为素文本或部分皮肤，不是错误）；
 *  - [maxOutputChars]：单条产物闸（**只拦失控产物**，不拦合法膨胀 —— 实测 `X`→`[爱丽丝]`
 *    这类 6 倍膨胀是美化脚本的正常写法，ST 从不因此拒绝替换；见方案 D3 修订）；
 *  - [maxScriptMs]/[maxTotalMs] + [SlowScriptRegistry]：超预算即降级 + 记名，同一坏脚本
 *    只付一次代价。
 *
 * **默认关（null）**：不传预算 = 现行行为逐字节不变（golden 契约）；只有显示通道传
 * [Display]，提示词/世界书通道**不降级**（降级会改模型输入 = 语义损失，见 D2）。
 */
data class RegexRunBudget(
    /** 单次 run 的累计耗时上限（毫秒）；超出后不再跑后续脚本。 */
    val maxTotalMs: Long = 400,
    /** 单条脚本耗时上限（毫秒）；超出 → 记降级 + 脚本进慢名单。 */
    val maxScriptMs: Long = 200,
    /** 累计文本长度上限（字符，进入每条脚本前检查）；超出 → 整条链停止。 */
    val maxInputChars: Int = 256 * 1024,
    /** 单条脚本替换产物长度上限（字符）；超出 → 该条作废。 */
    val maxOutputChars: Int = 256 * 1024,
) {
    companion object {
        /** 显示通道现行预算（唯一在环的调用方：DisplayRegexTransformer）。 */
        val Display = RegexRunBudget()
    }
}

/** 降级原因：输入超长（D6）。 */
internal const val WHY_BUDGET_INPUT = "降级：输入超长"

/** 降级原因：累计耗时超预算。 */
internal const val WHY_BUDGET_TOTAL = "降级：总耗时超预算"

/** 降级原因：命中慢脚本名单（本会话前次已判慢）。 */
internal const val WHY_BUDGET_SLOW = "降级：慢脚本跳过"

/** 降级原因：替换产物过大（该条作废，后续继续）。 */
internal const val WHY_BUDGET_OUTPUT = "降级：产物过大"

/**
 * 慢脚本名单：超 [RegexRunBudget.maxScriptMs] 的脚本记名，之后**显示通道**直接跳过
 * （提示词通道不查此名单）。键 = 脚本名 + findRegex —— 用户改名或改模式即视为新脚本重新
 * 给机会（保守正确）。
 *
 * 生命周期（2026-10-10 快照方案 D5）：**设备级**——[install] 注入落盘钩子后，冷进程装配期
 * 同步载入既有名单 ⇒ 冷/热进程同名单（变换跨进程确定，病态脚本冷启动零次执行）；不注入 =
 * 进程级（原行为，单测默认）。记名即回调落盘（罕见事件：每条病态脚本每进程至多一次）。
 */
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

    /** 名单规模（可观测/测试用）。 */
    fun size(): Int = keys.size

    /** 装配期装钩 + 载入持久名单（进程内一次；见 [DisplayRegexTransformer.installSlowScriptStore]）。 */
    fun install(loaded: Set<String>, saver: ((Set<String>) -> Unit)?) {
        keys.addAll(loaded)
        this.saver = saver
    }

    fun clearForTest() {
        keys.clear()
        saver = null
    }
}

/**
 * [RegexRunBudget] 的守门器：把检查点收在一处，[RegexEngine.run] 只调三个方法
 * （stopReason / overGrowth / onScriptDone），保持引擎主循环可读。
 */
internal class RegexBudgetGate(private val budget: RegexRunBudget) {

    private val startedAt = System.nanoTime()

    /** 本次 run 是否发生降级（进 [RegexRunResult.degraded]，供上层可观测）。 */
    var degraded = false
        private set

    /** 进某条脚本前的检查：非 null = 立即停止并返回该原因（[RegexEngine.run] 记 applied 后 break）。 */
    fun stopReason(current: String, script: RegexScript): String? {
        if (current.length > budget.maxInputChars) return fail(WHY_BUDGET_INPUT)
        if (elapsedMs() > budget.maxTotalMs) return fail(WHY_BUDGET_TOTAL)
        if (SlowScriptRegistry.isSlow(SlowScriptRegistry.keyOf(script))) return fail(WHY_BUDGET_SLOW)
        return null
    }

    /** 产物过大闸门：true = 该条脚本作废（不回写产物），主循环 continue 下一条。 */
    fun outputTooLarge(after: String): Boolean {
        val over = after.length > budget.maxOutputChars
        if (over) degraded = true
        return over
    }

    /** 单条脚本收尾：超单条预算 → 标降级 + 记慢名单。 */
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