package com.mine.minechat.core.domain.prompt.preset

import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.TavernPreset

/**
 * 内置默认预设：不依赖任何导入即可直接组装（对齐 MR DefaultPresetFactory，
 * 数据列表照搬其 12 项 DEFAULT_ORDER；方案.md §4.1 写「14 项」系笔误，以 MR 数据为准）。
 *
 * 与 MR 的差异（工程学修正，非语义偏差）：
 *  - 直接产出 [TavernPreset] 领域模型，不经 JSON 中转（MR 产 JSON 再解析）；
 *  - 所有条目显式 role="system"（MR 的 marker 条目缺 role 键，过 Python 参考实现
 *    轨迹会打印 `OK role=None`，见 PresetExpander KDoc 偏差说明）；
 *  - MR 的 prompt_order 组 character_id=100000 仅存在于其 JSON 形态，领域模型无组概念。
 *
 * 内容对齐 ST 默认：main/enhanceDefinitions 带固定引导词，nsfw/jailbreak 空内容
 * （展开时自然落 `跳过·空内容`），8 个 marker 槽位内容由组装期 [PresetExpander] 填。
 *
 * ⚠ 角色转变（2026-10-22 提示词模式路由 B4）：**回流兜底已被铲除**（st-boundary.md §1 第 5 条，
 * 「库中默认 → 本工厂 → 永不为 null」三级回落 2026-09-23 退役）——本对象现为**播种内容源**：
 * `BootstrapService.seedBuiltinPreset` 以 [create] 为内容、换 id 为 `BUILTIN_PRESET_ID` 幂等入库；
 * 消费路径对它零引用（不做回落），删除待用户明令。
 */
object DefaultPresetFactory {

    /** 全零 UUID：内置默认预设的固定 id（不与用户导入预设撞号）。 */
    const val DEFAULT_PRESET_ID = "00000000-0000-0000-0000-000000000000"
    const val DEFAULT_NAME = "默认预设"

    val DEFAULT_ORDER = listOf(
        "main", "worldInfoBefore", "personaDescription", "charDescription",
        "charPersonality", "scenario", "enhanceDefinitions", "nsfw",
        "worldInfoAfter", "dialogueExamples", "chatHistory", "jailbreak",
    )

    /** marker 槽位（组装期动态填内容），其余（main/enhanceDefinitions/nsfw/jailbreak）用自有 content。 */
    private val MARKERS = setOf(
        "worldInfoBefore", "personaDescription", "charDescription", "charPersonality",
        "scenario", "worldInfoAfter", "dialogueExamples", "chatHistory",
    )

    fun create(): TavernPreset = TavernPreset(
        id = DEFAULT_PRESET_ID,
        name = DEFAULT_NAME,
        entries = DEFAULT_ORDER.mapIndexed { i, identifier -> entry(i, identifier) },
    )

    /** 默认启停：仅 enhanceDefinitions 默认关（对齐 MR defaultEnabled）。 */
    private fun entry(index: Int, identifier: String) = PresetEntry(
        entryIndex = index,
        identifier = identifier,
        name = nameOf(identifier),
        enabled = identifier != "enhanceDefinitions",
        role = "system",
        content = contentOf(identifier),
        systemPrompt = true,
        marker = identifier in MARKERS,
    )

    private fun nameOf(identifier: String) = when (identifier) {
        "main" -> "Main Prompt"
        "nsfw" -> "Auxiliary Prompt"
        "dialogueExamples" -> "Chat Examples"
        "jailbreak" -> "Post-History Instructions"
        "chatHistory" -> "Chat History"
        "worldInfoAfter" -> "World Info (after)"
        "worldInfoBefore" -> "World Info (before)"
        "enhanceDefinitions" -> "Enhance Definitions"
        "charDescription" -> "Char Description"
        "charPersonality" -> "Char Personality"
        "scenario" -> "Scenario"
        "personaDescription" -> "Persona Description"
        else -> identifier
    }

    private fun contentOf(identifier: String) = when (identifier) {
        "main" -> "Write {{char}}'s next reply in a fictional chat " +
            "between {{char}} and {{user}}."
        "enhanceDefinitions" -> "If you have more knowledge of {{char}}, add to the " +
            "character's lore and personality to enhance them but keep the " +
            "Character Sheet's definitions absolute."
        else -> ""
    }
}
