package com.mine.minechat.core.domain.prompt.preset

import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.TavernPreset

// 内置默认预设工厂：不依赖导入即可直接组装（12 项 DEFAULT_ORDER，内容对齐 ST 默认）。
// 现为播种内容源：BootstrapService.seedBuiltinPreset 以 create() 幂等入库；消费路径对它零引用。
object DefaultPresetFactory {

    // 全零 UUID：内置默认预设的固定 id（不与用户导入预设撞号）。
    const val DEFAULT_PRESET_ID = "00000000-0000-0000-0000-000000000000"
    const val DEFAULT_NAME = "默认预设"

    val DEFAULT_ORDER = listOf(
        "main", "worldInfoBefore", "personaDescription", "charDescription",
        "charPersonality", "scenario", "enhanceDefinitions", "nsfw",
        "worldInfoAfter", "dialogueExamples", "chatHistory", "jailbreak",
    )

    // marker 槽位（组装期动态填内容），其余用自有 content。
    private val MARKERS = setOf(
        "worldInfoBefore", "personaDescription", "charDescription", "charPersonality",
        "scenario", "worldInfoAfter", "dialogueExamples", "chatHistory",
    )

    fun create(): TavernPreset = TavernPreset(
        id = DEFAULT_PRESET_ID,
        name = DEFAULT_NAME,
        entries = DEFAULT_ORDER.mapIndexed { i, identifier -> entry(i, identifier) },
    )

    // 默认启停：仅 enhanceDefinitions 默认关。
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