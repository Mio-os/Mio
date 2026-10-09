package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.RegexScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * 显示换肤持久指纹锁定（[DisplaySkinFingerprints]，2026-10-10 快照层）：指纹是 L2 缓存键与
 * 磁盘条目的失效凭证——**同值恒同输出**（跨进程/跨设备稳定）+ **任一输入变 ⇒ 变**（防静默旧皮）。
 * 宏指纹刻意不含 messages（动态宏走烘焙定格语义，见快照方案 D3）。
 */
class DisplaySkinFingerprintsTest {

    private fun script(
        name: String = "s",
        find: String = "a",
        replace: String = "b",
        disabled: Boolean = false,
        minDepth: Int? = null,
    ) = RegexScript(
        id = name, name = name, findRegex = find, replaceString = replace,
        placement = listOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT),
        scope = RegexScope.GLOBAL, disabled = disabled, minDepth = minDepth,
    )

    @Test
    fun macroStampIsStableForSameValuesAndSensitiveToEachField() {
        val base = DisplaySkinFingerprints.macroStamp("甲", "u", "p", "m", "c1")
        assertEquals(base, DisplaySkinFingerprints.macroStamp("甲", "u", "p", "m", "c1")) // 同值恒同
        assertNotEquals(base, DisplaySkinFingerprints.macroStamp("乙", "u", "p", "m", "c1")) // char
        assertNotEquals(base, DisplaySkinFingerprints.macroStamp("甲", "v", "p", "m", "c1")) // user
        assertNotEquals(base, DisplaySkinFingerprints.macroStamp("甲", "u", "q", "m", "c1")) // persona
        assertNotEquals(base, DisplaySkinFingerprints.macroStamp("甲", "u", "p", "n", "c1")) // model
        assertNotEquals(base, DisplaySkinFingerprints.macroStamp("甲", "u", "p", "m", "c2")) // chatId
    }

    @Test
    fun macroStampDoesNotIncludeMessagesOrTime() {
        // 动态宏定格语义：消息列表/时间不在指纹里 ⇒ 指纹只随五值变
        assertEquals(
            DisplaySkinFingerprints.macroStamp("a", "u", "p", "m", "c"),
            DisplaySkinFingerprints.macroStamp("a", "u", "p", "m", "c"),
        )
    }

    @Test
    fun scriptsStampIsStableOrderSensitiveAndFieldSensitive() {
        val s1 = script()
        val s2 = script()
        assertEquals(
            DisplaySkinFingerprints.scriptsStamp(listOf(s1, script(name = "t"))),
            DisplaySkinFingerprints.scriptsStamp(listOf(s2, script(name = "t"))), // 全值等 ⇒ 同指纹
        )
        // 换序 = 不同指纹（脚本链是有序的）
        assertNotEquals(
            DisplaySkinFingerprints.scriptsStamp(listOf(script(), script(name = "t"))),
            DisplaySkinFingerprints.scriptsStamp(listOf(script(name = "t"), script())),
        )
        // 任一字段变 ⇒ 指纹变（findRegex / replaceString / disabled / 深度窗……）
        assertNotEquals(
            DisplaySkinFingerprints.scriptsStamp(listOf(script())),
            DisplaySkinFingerprints.scriptsStamp(listOf(script(find = "z"))),
        )
        assertNotEquals(
            DisplaySkinFingerprints.scriptsStamp(listOf(script())),
            DisplaySkinFingerprints.scriptsStamp(listOf(script(replace = "c"))),
        )
        assertNotEquals(
            DisplaySkinFingerprints.scriptsStamp(listOf(script())),
            DisplaySkinFingerprints.scriptsStamp(listOf(script(disabled = true))),
        )
        assertNotEquals(
            DisplaySkinFingerprints.scriptsStamp(listOf(script())),
            DisplaySkinFingerprints.scriptsStamp(listOf(script(minDepth = 2))),
        )
        // 增删 ⇒ 变
        assertNotEquals(
            DisplaySkinFingerprints.scriptsStamp(listOf(script())),
            DisplaySkinFingerprints.scriptsStamp(emptyList()),
        )
    }

    @Test
    fun contentStampDistinguishesEditAndMatchesEqualContent() {
        assertEquals(
            DisplaySkinFingerprints.contentStamp("旧原文"),
            DisplaySkinFingerprints.contentStamp("旧原文"),
        )
        assertNotEquals(
            DisplaySkinFingerprints.contentStamp("旧原文"),
            DisplaySkinFingerprints.contentStamp("新原文"),
        )
    }

    @Test
    fun evaluatorPublishesContextStampFromFiveValues() {
        val ev = DisplayMacroEvaluator()
        ev.update(assistantName = "甲", userName = "u", persona = "", modelName = "m", chatId = "c1", messages = emptyList())
        assertEquals(DisplaySkinFingerprints.macroStamp("甲", "u", "", "m", "c1"), ev.contextStamp)
        ev.update(assistantName = "乙", userName = "u", persona = "", modelName = "m", chatId = "c1", messages = emptyList())
        assertEquals(DisplaySkinFingerprints.macroStamp("乙", "u", "", "m", "c1"), ev.contextStamp) // 刷新即随值变
    }
}
