package com.mine.minechat.core.domain.prompt.macro.engine

import kotlin.random.Random

/**
 * droll 移植 —— ST `node_modules/droll/droll.js`（{{roll}} 消费面，方案 §4.2）。
 *
 * 逐字节对照：parse = `/^([1-9]\d*)?d([1-9]\d*)([+-]\d+)?$/i`；numDice = 组1 || 1；
 * numSides = 组2；modifier = 组3 || 0；validate = parse 非 false；roll = parse 失败 → false，
 * 每骰 `1 + Math.floor(random() * numSides)`，total = Σrolls + modifier。
 *
 * 结构适配：Math.random → 注入 [Random]（golden harness 可确定性；R-12 性质等价）；
 * 超出 Int 域的骰数/面数（JS 为 double，可致天文循环）→ parse 失败（文档化偏差；
 * ST 同样不可用——浏览器实际会挂起，无 golden 覆盖）。
 */
internal object DiceRoll {

    /** ST droll.roll 返回值（{rolls, total}；false → null）。 */
    data class RollResult(val rolls: List<Int>, val total: Long)

    private data class Formula(val numDice: Int, val numSides: Int, val modifier: Int)

    private val PARSE_REGEX = Regex("^([1-9]\\d*)?d([1-9]\\d*)([+-]\\d+)?$", RegexOption.IGNORE_CASE)

    private fun parse(formula: String): Formula? {
        val m = PARSE_REGEX.matchEntire(formula) ?: return null
        val g = m.groupValues
        val numDice = if (g[1].isEmpty()) 1 else g[1].toIntOrNull() ?: return null
        val numSides = g[2].toIntOrNull() ?: return null
        val modifier = if (g[3].isEmpty()) 0 else g[3].toIntOrNull() ?: return null
        return Formula(numDice, numSides, modifier)
    }

    /** ST droll.validate。 */
    fun validate(formula: String): Boolean = parse(formula) != null

    /** ST droll.roll（false → null）。 */
    fun roll(formula: String, random: Random): RollResult? {
        val parsed = parse(formula) ?: return null
        val rolls = ArrayList<Int>(parsed.numDice)
        for (i in 0 until parsed.numDice) {
            rolls += 1 + (random.nextDouble() * parsed.numSides).toInt() // Math.floor(random()*numSides)
        }
        return RollResult(rolls, rolls.sumOf { it.toLong() } + parsed.modifier)
    }
}
