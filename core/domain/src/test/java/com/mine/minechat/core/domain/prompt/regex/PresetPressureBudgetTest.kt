package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 真实预设压力夹具：findRegex 逐字取自用户预设，验证预算护栏行为（不依赖壁钟）
// 覆盖：预算耗尽不换肤、合法放大不被误杀、失控产物只作废该条
class PresetPressureBudgetTest {

    private val engine = RegexEngine()

    // 预设真实模式 `2去多余内容`（逐字）
    private val excessContentPattern =
        """/(<disclaimer>.*?</disclaimer>)|(<guifan>.*?</guifan>)|(<danmu>.*?</danmu>)|(<options>.*?</options>)|```start|```end|<done>|`<done>`|(.*?</think(ing)?>(\n)?)|(<think(ing)?>[\s\S]*<\/think(ing)?>(\n)?)|(.*?</konatan_planning~>(\n)?)/gs"""

    // 预设真实模式 `0可爱美化选项栏`（逐字）
    private val optionsPanelPattern = """/<options\s*>[\s\S]*?<\/options\s*>/gi"""

    private fun script(name: String, find: String, replace: String = "") = RegexScript(
        id = name, name = name, findRegex = find, replaceString = replace,
        placement = listOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT),
        scope = RegexScope.GLOBAL, markdownOnly = true,
    )

    @Test
    fun presetExcessContentChainIsStoppedWhenBudgetExhausted() {
        val scripts = List(3) { i -> script("2去多余内容#$i", excessContentPattern) }
        val text = "a".repeat(6_000)

        // 无预算（现行行为）：整条链跑满 3 条 —— 即实机上「一条链把主线程挂住几分钟」的形态
        val legacy = engine.run(text, scripts)
        assertEquals(3, legacy.applied.size)
        assertFalse(legacy.degraded)

        // 预算耗尽：整链不换肤、返原文、记降级 + 原因
        val budgeted = engine.run(text, scripts, budget = RegexRunBudget(maxTotalMs = -1))
        assertEquals(1, budgeted.applied.size)
        assertEquals(text, budgeted.text)
        assertEquals(WHY_BUDGET_TOTAL, budgeted.applied.single().why)
        assertTrue(budgeted.degraded)
    }

    @Test
    fun presetOptionsPanelExpansionIsNotGated() {
        // 真实形状：单选面板 → 8KB 级 HTML 皮肤（合法放大，ST 从不拒绝）
        val html = "<div>" + "x".repeat(8_000) + "</div>"
        val r = engine.run(
            "前缀 <options>选项甲|选项乙</options> 后缀",
            listOf(script("0可爱美化选项栏", optionsPanelPattern, html)),
            budget = RegexRunBudget.Display,
        )
        assertFalse(r.degraded)
        assertTrue(r.applied.single().ok)
        assertEquals("前缀 $html 后缀", r.text)
    }

    @Test
    fun runawayProductIsVoidedButChainKeepsWorking() {
        // 失控产物（超 maxOutputChars）→ 该条作废、后续脚本仍在**未放大**文本上继续
        val scripts = listOf(
            script("0可爱美化选项栏", optionsPanelPattern, "y".repeat(10_000)),
            script("尾部清理", "后缀", "尾"),
        )
        val r = engine.run(
            "前缀 <options>选项</options> 后缀",
            scripts,
            budget = RegexRunBudget(maxOutputChars = 1_024),
        )
        assertTrue(r.degraded)
        assertEquals(WHY_BUDGET_OUTPUT, r.applied.first().why)
        assertEquals("前缀 <options>选项</options> 尾", r.text)
    }
}