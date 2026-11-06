package com.mine.minechat.core.domain.prompt.preset

import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.TavernPreset

// 预设工厂：两个形态共用 12 条目结构（ST 格式兼容）——
// create() = 用户新建模板（全量，仅 enhanceDefinitions 关）；
// createMinimal() = 内置地板（仅 main + 世界书两槽 + chatHistory 启用）。
// 现为播种内容源：BootstrapService.seedBuiltinPreset 以 createMinimal() 幂等入库。
object DefaultPresetFactory {

    // 全零 UUID：内置默认预设的固定 id（不与用户导入预设撞号）。
    const val DEFAULT_PRESET_ID = "00000000-0000-0000-0000-000000000000"
    const val DEFAULT_NAME = "默认预设"

    val DEFAULT_ORDER = listOf(
        "main", "worldInfoBefore", "personaDescription", "charDescription",
        "charPersonality", "scenario", "enhanceDefinitions", "nsfw",
        "worldInfoAfter", "dialogueExamples", "chatHistory", "jailbreak",
    )

    // 结构性槽位（盒子，组装期动态填内容）：世界书两槽 + 聊天历史；此外不存在任何 marker。
    val STRUCTURAL_MARKERS = setOf("worldInfoBefore", "worldInfoAfter", "chatHistory")

    // 内置条目的宏站位（单一权威源）：marker=false 普通内容条目，默认内容 = 对应卡字段宏；
    // StPresetMapper 导入换算与 BootstrapService 存量形状自愈同源取此表。
    val CARD_FIELD_MACRO = mapOf(
        "main" to "{{charPrompt}}",
        "jailbreak" to "{{charInstruction}}",
        "charDescription" to "{{description}}",
        "charPersonality" to "{{personality}}",
        "scenario" to "{{scenario}}",
        "personaDescription" to "{{persona}}",
        "dialogueExamples" to "{{mesExamplesRaw}}",
    )

    // 用户模板启用面：仅 enhanceDefinitions 关（ST 默认）
    private val USER_ENABLED = DEFAULT_ORDER.filter { it != "enhanceDefinitions" }.toSet()

    // 内置地板启用面：main + 世界书两槽 + chatHistory
    private val MINIMAL_ENABLED = setOf("main", "worldInfoBefore", "worldInfoAfter", "chatHistory")

    // 用户新建模板：全量结构，仅 enhanceDefinitions 默认关
    fun create(): TavernPreset = build(enabled = USER_ENABLED)

    // 内置地板：极简——main 宏站位（卡 system_prompt）+ 世界书两槽 + chatHistory
    fun createMinimal(): TavernPreset = build(enabled = MINIMAL_ENABLED)

    private fun build(enabled: Set<String>) = TavernPreset(
        id = DEFAULT_PRESET_ID,
        name = DEFAULT_NAME,
        entries = DEFAULT_ORDER.mapIndexed { i, identifier ->
            entry(i, identifier, enabled)
        },
    )

    private fun entry(index: Int, identifier: String, enabled: Set<String>) = PresetEntry(
        entryIndex = index,
        identifier = identifier,
        name = nameOf(identifier),
        enabled = identifier in enabled,
        role = "system",
        content = CARD_FIELD_MACRO[identifier] ?: "",
        systemPrompt = true,
        marker = identifier in STRUCTURAL_MARKERS,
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
}
