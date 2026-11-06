package com.mine.minechat.core.domain.prompt.preset

import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.TavernPreset

// 预设工厂：两个形态共用 12 槽结构（ST 格式兼容）——
// create() = 用户新建模板（全量，仅 enhanceDefinitions 关）；
// createMinimal() = 内置地板（#73 单组装路线：对齐原 SIMPLE 输出，仅 main + 世界书两槽 + chatHistory 启用）。
// 现为播种内容源：BootstrapService.seedBuiltinPreset 以 createMinimal() 幂等入库；消费路径对工厂零引用。
object DefaultPresetFactory {

    // 全零 UUID：内置默认预设的固定 id（不与用户导入预设撞号）。
    const val DEFAULT_PRESET_ID = "00000000-0000-0000-0000-000000000000"
    const val DEFAULT_NAME = "默认预设"

    val DEFAULT_ORDER = listOf(
        "main", "worldInfoBefore", "personaDescription", "charDescription",
        "charPersonality", "scenario", "enhanceDefinitions", "nsfw",
        "worldInfoAfter", "dialogueExamples", "chatHistory", "jailbreak",
    )

    // 结构性 marker 槽位（组装期动态填内容）：世界书两槽 + 聊天历史；main 的 marker 由形态决定。
    private val MARKERS = setOf("worldInfoBefore", "worldInfoAfter", "chatHistory")

    // 卡字段条目的宏站位（单一权威源）：marker=false 普通内容条目，默认内容 = 对应卡字段宏；
    // StPresetMapper 导入换算与 BootstrapService 存量形状自愈同源取此表。
    val CARD_FIELD_MACRO = mapOf(
        "charDescription" to "{{description}}",
        "charPersonality" to "{{personality}}",
        "scenario" to "{{scenario}}",
        "personaDescription" to "{{persona}}",
        "dialogueExamples" to "{{mesExamplesRaw}}",
    )

    // 用户模板启用面：仅 enhanceDefinitions 关（ST 默认）
    private val USER_ENABLED = DEFAULT_ORDER.filter { it != "enhanceDefinitions" }.toSet()

    // 内置地板启用面：main + 世界书两槽 + chatHistory（对齐原 SIMPLE：助手系统提示 + 历史，零注入）
    private val MINIMAL_ENABLED = setOf("main", "worldInfoBefore", "worldInfoAfter", "chatHistory")

    // 用户新建模板：全量结构，仅 enhanceDefinitions 默认关
    fun create(): TavernPreset = build(enabled = USER_ENABLED, mainContent = MAIN_RP_CONTENT, mainMarker = false)

    // 内置地板：极简——main 为 marker 槽（卡系统提示经 buildSlots 直接顶上，对齐原 SIMPLE 语义）
    fun createMinimal(): TavernPreset = build(enabled = MINIMAL_ENABLED, mainContent = "", mainMarker = true)

    private fun build(enabled: Set<String>, mainContent: String, mainMarker: Boolean) = TavernPreset(
        id = DEFAULT_PRESET_ID,
        name = DEFAULT_NAME,
        entries = DEFAULT_ORDER.mapIndexed { i, identifier ->
            entry(i, identifier, enabled, mainContent, mainMarker)
        },
    )

    private fun entry(index: Int, identifier: String, enabled: Set<String>, mainContent: String, mainMarker: Boolean) = PresetEntry(
        entryIndex = index,
        identifier = identifier,
        name = nameOf(identifier),
        enabled = identifier in enabled,
        role = "system",
        content = if (identifier == "main") mainContent else CARD_FIELD_MACRO[identifier] ?: "",
        systemPrompt = true,
        marker = if (identifier == "main") mainMarker else identifier in MARKERS,
    )

    private val MAIN_RP_CONTENT = "Write {{char}}'s next reply in a fictional chat " +
        "between {{char}} and {{user}}."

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