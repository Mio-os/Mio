package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ST 正则调度路由锁定（[PipelineRegexRouting] + [PromptBuilder] 步骤 9 联动；
 * 语义出处 = 真实抓包 st_req.txt，PromptBuilder KDoc 偏差 5）：
 * 类型路由、深度窗口、ephemerality 四象限、系统块/WI 条目免疫、g 全替换接线。
 */
class PipelineRegexRoutingTest {

    private fun script(
        name: String = "s",
        find: String,
        replace: String = "",
        placement: List<RegexPlacement> = emptyList(),
        markdownOnly: Boolean = false,
        promptOnly: Boolean = false,
        minDepth: Int? = null,
        maxDepth: Int? = null,
        disabled: Boolean = false,
    ) = RegexScript(
        id = name, name = name, findRegex = find, replaceString = replace,
        placement = placement, disabled = disabled, scope = RegexScope.PRESET,
        markdownOnly = markdownOnly, promptOnly = promptOnly,
        minDepth = minDepth, maxDepth = maxDepth,
    )

    /** 生产接线面同款白名单（[1,2,5]）；卡只强制 name。 */
    private val config = PipelineConfig(
        cardRequire = listOf("name"),
        regexExecute = true,
        regexPlacements = listOf(
            RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT, RegexPlacement.WORLD_INFO))

    // ── 槽位 → 类型路由 ──

    @Test
    fun `chat slots route by role and other slots are immune`() {
        assertEquals(
            RegexPlacement.USER_INPUT, PipelineRegexRouting.chatPlacementOf("chatHistory·user"))
        assertEquals(
            RegexPlacement.AI_OUTPUT, PipelineRegexRouting.chatPlacementOf("chatHistory·assistant"))
        assertNull(PipelineRegexRouting.chatPlacementOf("main"))
        assertNull(PipelineRegexRouting.chatPlacementOf("worldInfoAfter"))
        assertNull(PipelineRegexRouting.chatPlacementOf("WIDepth·d1"))
        assertNull(PipelineRegexRouting.chatPlacementOf("1_memory"))
    }

    // ── ephemerality 四象限（prompt 语境）──

    @Test
    fun `promptVisible skips pure display skin only`() {
        assertTrue(PipelineRegexRouting.promptVisible(script(find = "a")))
        assertTrue(PipelineRegexRouting.promptVisible(script(find = "a", promptOnly = true)))
        assertTrue(PipelineRegexRouting.promptVisible(
            script(find = "a", markdownOnly = true, promptOnly = true)))
        assertFalse(PipelineRegexRouting.promptVisible(script(find = "a", markdownOnly = true)))
    }

    // ── ephemerality 四象限（显示语境，promptVisible 的镜像）──

    @Test
    fun `displayVisible skips pure prompt decoration only`() {
        assertTrue(PipelineRegexRouting.displayVisible(script(find = "a")))
        assertTrue(PipelineRegexRouting.displayVisible(script(find = "a", markdownOnly = true)))
        assertFalse(PipelineRegexRouting.displayVisible(script(find = "a", promptOnly = true)))
        assertTrue(PipelineRegexRouting.displayVisible(
            script(find = "a", markdownOnly = true, promptOnly = true)))
    }

    // ── 深度窗口守卫（ST engine.js:362-372：minDepth ≥ -1 / maxDepth ≥ 0 才参与判定）──

    @Test
    fun `depth window guards treat ST unset minus one as unlimited on both channels`() {
        val kind = RegexPlacement.USER_INPUT
        // ST 编辑器「未设」存 -1（StRegexMapper 原样导入）：maxDepth=-1 = 不限深。
        // 旧实现无守卫 → depth > -1 恒真 → 全深度误杀；依 ST 源码修正，prompt/显示两通道一致
        val unsetMax = script(find = "a", placement = listOf(kind), maxDepth = -1)
        assertTrue(PipelineRegexRouting.applies(unsetMax, kind, 999, config))
        assertTrue(PipelineRegexRouting.displayApplies(unsetMax, kind, 999))
        val unsetMin = script(find = "a", placement = listOf(kind), minDepth = -1)
        assertTrue(PipelineRegexRouting.applies(unsetMin, kind, 0, config))
        assertTrue(PipelineRegexRouting.displayApplies(unsetMin, kind, 0))
        // 正常值仍闭区间生效（守卫不放宽 0/正数窗口）
        val maxZero = script(find = "a", placement = listOf(kind), maxDepth = 0)
        assertFalse(PipelineRegexRouting.applies(maxZero, kind, 1, config))
        // 显示语境深度最新 = 0：maxDepth=0 命中最新、免疫次新
        assertTrue(PipelineRegexRouting.displayApplies(maxZero, kind, 0))
        assertFalse(PipelineRegexRouting.displayApplies(maxZero, kind, 1))
    }

    // ── displayApplies 判定序（disabled / placement / 四象限）──

    @Test
    fun `displayApplies filters by disabled placement and quadrant`() {
        val kind = RegexPlacement.AI_OUTPUT
        val ok = script(find = "a", placement = listOf(kind))
        assertTrue(PipelineRegexRouting.displayApplies(ok, kind, 0))
        assertFalse(PipelineRegexRouting.displayApplies(ok.copy(disabled = true), kind, 0))
        assertFalse(PipelineRegexRouting.displayApplies(ok, RegexPlacement.USER_INPUT, 0))
        assertFalse(PipelineRegexRouting.displayApplies(ok.copy(promptOnly = true), kind, 0))
        assertTrue(PipelineRegexRouting.displayApplies(ok.copy(markdownOnly = true), kind, 0))
    }

    // ── applies 判定序 ──

    @Test
    fun `applies filters by kind whitelist depth window and onlyNames`() {
        val s = script(find = "a", placement = listOf(RegexPlacement.USER_INPUT), maxDepth = 1)
        val kind = RegexPlacement.USER_INPUT
        assertTrue(PipelineRegexRouting.applies(s, kind, depth = 1, config = config))
        assertFalse(PipelineRegexRouting.applies(s, kind, depth = 2, config = config))
        assertFalse(PipelineRegexRouting.applies(s, RegexPlacement.AI_OUTPUT, 1, config))
        assertFalse(PipelineRegexRouting.applies(s.copy(disabled = true), kind, 1, config))
        // 配置白名单不含该类型 → 不跑（配置.py [1,5] 实验态：AI_OUTPUT 脚本对聊天不生效）
        val py = config.copy(regexPlacements =
            listOf(RegexPlacement.USER_INPUT, RegexPlacement.WORLD_INFO))
        assertFalse(PipelineRegexRouting.applies(
            script(find = "a", placement = listOf(RegexPlacement.AI_OUTPUT)),
            RegexPlacement.AI_OUTPUT, 1, py))
        // onlyNames（空 = 不过滤）
        assertFalse(PipelineRegexRouting.applies(
            s, kind, 1, config.copy(regexOnlyNames = listOf("别的"))))
        assertTrue(PipelineRegexRouting.applies(
            s, kind, 1, config.copy(regexOnlyNames = listOf("s"))))
        // minDepth 闭区间
        val min = script(find = "a", placement = listOf(kind), minDepth = 10)
        assertFalse(PipelineRegexRouting.applies(min, kind, 9, config))
        assertTrue(PipelineRegexRouting.applies(min, kind, 10, config))
    }

    // ── 全链联动（PromptBuilder 步骤 9）──

    @Test
    fun `system blocks never receive chat regexes`() {
        val r = PromptBuilder.build(
            card = PipelineCard(name = "角", description = "X描述"),
            preset = null,
            regexScripts = listOf(script(
                find = "/(.*)/s", replace = "«\$1»",
                placement = listOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT))),
            history = listOf(
                PipelineHistoryMessage("assistant", "开场"),
                PipelineHistoryMessage("user", "你好")),
            config = config)
        assertEquals("X描述", r.messages.first { it.slot == "charDescription" }.content)
        assertEquals("«开场»", r.messages.first { it.slot == "chatHistory·assistant" }.content)
        assertEquals("«你好»", r.messages.first { it.slot == "chatHistory·user" }.content)
    }

    @Test
    fun `maxDepth window counts from latest chat message`() {
        // 复刻 包裹最新指示（placement=[1]、maxDepth=1）：只包最新 user 行，历史行免疫
        val r = PromptBuilder.build(
            card = PipelineCard(name = "角"),
            preset = null,
            regexScripts = listOf(script(
                find = "^([\\s\\S]*)$", replace = "<最新互动>\n\$1\n</最新互动>",
                placement = listOf(RegexPlacement.USER_INPUT), maxDepth = 1)),
            history = listOf(
                PipelineHistoryMessage("assistant", "开场"),
                PipelineHistoryMessage("user", "第一句"),
                PipelineHistoryMessage("assistant", "回复"),
                PipelineHistoryMessage("user", "第二句")),
            config = config)
        val users = r.messages.filter { it.slot == "chatHistory·user" }
        assertEquals("第一句", users[0].content)
        assertEquals("<最新互动>\n第二句\n</最新互动>", users[1].content)
        assertEquals("开场", r.messages.first { it.slot == "chatHistory·assistant" }.content)
    }

    @Test
    fun `display-only script never runs in prompt`() {
        // 复刻卡内嵌 UI 正则（markdownOnly=T / promptOnly=F）：prompt 全程免疫
        val r = PromptBuilder.build(
            card = PipelineCard(name = "角", description = "描述"),
            preset = null,
            regexScripts = listOf(script(
                find = "描述", replace = "皮肤",
                placement = listOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT),
                markdownOnly = true)),
            history = listOf(PipelineHistoryMessage("user", "描述")),
            config = config)
        assertEquals("描述", r.messages.first { it.slot == "charDescription" }.content)
        assertEquals("描述", r.messages.first { it.slot == "chatHistory·user" }.content)
    }

    @Test
    fun `global flag removes all matches in chat message`() {
        // 复刻 八股抹除（/…/g、markdownOnly+promptOnly 皆真 → prompt 照跑、全替换）
        val r = PromptBuilder.build(
            card = PipelineCard(name = "角"),
            preset = null,
            regexScripts = listOf(script(
                find = "/突然|忽然/g", replace = "",
                placement = listOf(RegexPlacement.AI_OUTPUT),
                markdownOnly = true, promptOnly = true)),
            history = listOf(PipelineHistoryMessage("assistant", "他突然停步，忽然回头")),
            config = config)
        assertEquals(
            "他停步，回头",
            r.messages.single { it.slot == "chatHistory·assistant" }.content)
    }
}
