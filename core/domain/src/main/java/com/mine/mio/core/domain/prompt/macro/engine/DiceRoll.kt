package com.mine.mio.core.domain.prompt.macro.engine

import kotlin.random.Random

// droll 骰子表达式移植（ST droll.js，{{roll}} 消费面）：解析 NdM±K 公式并掷骰求和
internal object DiceRoll {

    // 掷骰结果（rolls + 总和）
    data class RollResult(val rolls: List<Int>, val total: Long)

    private data class Formula(val numDice: Int, val numSides: Int, val modifier: Int)

    private val PARSE_REGEX = Regex("^([1-9]\\d*)?d([1-9]\\d*)([+-]\\d+)?$", RegexOption.IGNORE_CASE)

    private const val MAX_DICE = 100
    private const val MAX_SIDES = 10_000

    private fun parse(formula: String): Formula? {
        val m = PARSE_REGEX.matchEntire(formula) ?: return null
        val g = m.groupValues
        val numDice = if (g[1].isEmpty()) 1 else g[1].toIntOrNull() ?: return null
        val numSides = g[2].toIntOrNull() ?: return null
        if (numDice !in 1..MAX_DICE || numSides !in 1..MAX_SIDES) return null
        val modifier = if (g[3].isEmpty()) 0 else g[3].toIntOrNull() ?: return null
        return Formula(numDice, numSides, modifier)
    }

    // 校验公式是否合法
    fun validate(formula: String): Boolean = parse(formula) != null

    // 掷骰，公式非法返回 null
    fun roll(formula: String, random: Random): RollResult? {
        val parsed = parse(formula) ?: return null
        val rolls = ArrayList<Int>(parsed.numDice)
        for (i in 0 until parsed.numDice) {
            rolls += 1 + (random.nextDouble() * parsed.numSides).toInt() // Math.floor(random()*numSides)
        }
        return RollResult(rolls, rolls.sumOf { it.toLong() } + parsed.modifier)
    }
}
