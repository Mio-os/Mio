package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.preset.pe
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.TavernPreset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// 技能目录宏在真实组装管线（单组装路线）里的端到端行为：{{skill}} 展开成目录行；空目录丢空不泄漏；
// 注入位置/角色由预设条目决定（不摆位不注入 = 零隐式注入，同记忆宏纪律）。
class SkillMacrosInPipelineTest {

    private fun card() = PipelineCard(name = "角色", description = "描述", firstMes = "开场")

    private fun presetWith(vararg entries: PresetEntry) =
        TavernPreset(id = "p1", name = "测试预设", entries = entries.toList())

    private fun preset(mainContent: String = "主提示") = presetWith(
        pe(0, "main", mainContent),
        pe(1, "chatHistory", "", marker = true),
    )

    private fun config(catalog: String) = PipelineConfig(
        cardRequire = listOf("name"),
        userName = "U",
        skillCatalog = catalog,
    )

    @Test
    fun presetEntryExpandsSkillMacro() {
        val preset = presetWith(
            pe(0, "main", "主提示"),
            pe(1, "skills", "## 可用技能\n{{skill}}"),
        )
        val result = PromptBuilder.build(
            card = card(),
            preset = preset,
            history = emptyList(),
            config = config("· excel：公式排错"),
        )
        assertTrue(
            result.messages.any { it.content.contains("· excel：公式排错") },
            "预设条目里的技能宏应展开；实际=${result.messages.map { it.content }}",
        )
    }

    @Test
    fun emptyCatalogDropsEntryInsteadOfLeakingSyntax() {
        val preset = presetWith(
            pe(0, "main", "主提示"),
            pe(1, "skills", "{{skill}}"),
        )
        val result = PromptBuilder.build(
            card = card(),
            preset = preset,
            history = emptyList(),
            config = config(""),
        )
        val all = result.messages.joinToString("") { it.content }
        assertTrue(!all.contains("{{skill}}") && !all.contains("skill}}"), "空目录不得泄漏宏语法；实际=$all")
    }

    @Test
    fun skillEntryRoleIsPresetControlled() {
        // 用户可把技能目录设成 user 消息（注入位置/角色由预设决定——宏引擎不擅自摆位）
        val preset = presetWith(
            pe(0, "main", "主提示"),
            pe(1, "skills", "{{skill}}", role = "user"),
        )
        val result = PromptBuilder.build(
            card = card(),
            preset = preset,
            history = emptyList(),
            config = config("· s：描述"),
        )
        val skillMsg = result.messages.firstOrNull { it.content.contains("· s：描述") }
        assertEquals("user", skillMsg?.role, "技能目录块的角色应由预设条目 role 决定")
    }

    @Test
    fun noPlacementNoInjection() {
        // 不摆位 = 目录内容绝不出现（零隐式注入：池子只经宏站位取值）
        val result = PromptBuilder.build(
            card = card(),
            preset = preset(mainContent = "主提示，没有技能宏"),
            history = emptyList(),
            config = config("· 隐藏技能：不该出现"),
        )
        val all = result.messages.joinToString("") { it.content }
        assertTrue(!all.contains("不该出现"), "未摆位时目录不得注入；实际=$all")
    }
}
