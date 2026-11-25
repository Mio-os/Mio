package com.mine.mio.core.domain.prompt.preset

import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.TavernPreset

// 预设工厂：统一 14 条目结构（ST 兼容槽位 + 尾部 Gen-UI / 插件开发能力开关）。
// 常见内置槽位（用户设定、角色描述、角色性格、场景、示例、历史等）默认开启；
// 仅 enhanceDefinitions、Gen-UI、插件开发默认关闭，按需开启。
object DefaultPresetFactory {

    // 全零 UUID：内置默认预设的固定 id（不与用户导入预设撞号）。
    const val DEFAULT_PRESET_ID = "00000000-0000-0000-0000-000000000000"
    const val DEFAULT_NAME = "默认预设"

    val DEFAULT_ORDER = listOf(
        "main", "worldInfoBefore", "personaDescription", "charDescription",
        "charPersonality", "scenario", "enhanceDefinitions", "nsfw",
        "worldInfoAfter", "dialogueExamples", "chatHistory", "jailbreak",
        GenUiInstructions.ENTRY_IDENTIFIER,
        PluginDevInstructions.ENTRY_IDENTIFIER,
    )

    // 结构性槽位（盒子，组装期动态填内容）：世界书两槽 + 聊天历史；此外不存在任何 marker。
    val STRUCTURAL_MARKERS = setOf("worldInfoBefore", "worldInfoAfter", "chatHistory")

    // 内置条目的宏站位（单一权威源）：marker=false 普通内容条目，默认内容 = 对应卡字段宏；
    // StPresetMapper 导入换算与专用预设的卡字段开关同源取此表。
    val CARD_FIELD_MACRO = mapOf(
        "charDescription" to "{{description}}",
        "charPersonality" to "{{personality}}",
        "scenario" to "{{scenario}}",
        "personaDescription" to "{{persona}}",
        "dialogueExamples" to "{{mesExamplesRaw}}",
    )

    // 导入期 marker → 普通内容条目的转换面（StPresetMapper 消费）：卡字段宏站位条目 + main/jailbreak
    val CONTENT_MARKER_IDS: Set<String> = CARD_FIELD_MACRO.keys + setOf("main", "jailbreak")

    // 默认关闭的可选扩展项（其余常见内置槽位一律默认开启）
    private val DEFAULT_DISABLED = setOf(
        "enhanceDefinitions",
        GenUiInstructions.ENTRY_IDENTIFIER,
        PluginDevInstructions.ENTRY_IDENTIFIER,
    )

    private val DEFAULT_ENABLED = DEFAULT_ORDER.filterNot { it in DEFAULT_DISABLED }.toSet()

    // 用户新建预设模板：常见内置槽位全开，可选扩展项默认关
    fun create(): TavernPreset = build(enabled = DEFAULT_ENABLED)

    // 内置默认预设（BootstrapService 播种入口）：与 create() 同口径，开箱即用
    fun createMinimal(): TavernPreset = build(enabled = DEFAULT_ENABLED)

    // 专用预设保留标准条目，仅关闭指定条目并在标准槽位前插入独立扩展。
    fun createExtended(
        disabled: Set<String> = emptySet(),
        before: Map<String, List<PresetEntry>> = emptyMap(),
    ): TavernPreset {
        val base = create()
        val entries = buildList {
            base.entries.forEach { entry ->
                addAll(before[entry.identifier].orEmpty())
                add(entry.copy(enabled = entry.enabled && entry.identifier !in disabled))
            }
        }.mapIndexed { index, entry -> entry.copy(entryIndex = index) }
        return base.copy(entries = entries)
    }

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
        content = CARD_FIELD_MACRO[identifier] ?: contentOf(identifier),
        systemPrompt = true,
        marker = identifier in STRUCTURAL_MARKERS,
    )

    private fun contentOf(identifier: String): String = when (identifier) {
        GenUiInstructions.ENTRY_IDENTIFIER -> GenUiInstructions.TEXT
        PluginDevInstructions.ENTRY_IDENTIFIER -> PluginDevInstructions.TEXT
        else -> ""
    }

    fun genUiEntry(entryIndex: Int): PresetEntry = PresetEntry(
        entryIndex = entryIndex,
        identifier = GenUiInstructions.ENTRY_IDENTIFIER,
        name = GenUiInstructions.ENTRY_NAME,
        enabled = false,
        role = "system",
        content = GenUiInstructions.TEXT,
        systemPrompt = true,
    )

    fun pluginDevEntry(entryIndex: Int): PresetEntry = PresetEntry(
        entryIndex = entryIndex,
        identifier = PluginDevInstructions.ENTRY_IDENTIFIER,
        name = PluginDevInstructions.ENTRY_NAME,
        enabled = false,
        role = "system",
        content = PluginDevInstructions.TEXT,
        systemPrompt = true,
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
        GenUiInstructions.ENTRY_IDENTIFIER -> GenUiInstructions.ENTRY_NAME
        PluginDevInstructions.ENTRY_IDENTIFIER -> PluginDevInstructions.ENTRY_NAME
        else -> identifier
    }
}
