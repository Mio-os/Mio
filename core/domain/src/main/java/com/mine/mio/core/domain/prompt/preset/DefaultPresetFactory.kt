package com.mine.mio.core.domain.prompt.preset

import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.TavernPreset

// 默认预设工厂：全显式可视化条目（零世界书槽位、零暗箱隐式注入），开箱按 KV-Cache 友好前缀排布，
// 用户可随时在预设页自由开关、编辑与拖拽任意条目位置。
object DefaultPresetFactory {

    // 全零 UUID：独立默认预设模板固定 id；播种入库时由 BuiltinPresetSeeder 覆写为 BUILTIN_PRESET_ID。
    const val DEFAULT_PRESET_ID = "00000000-0000-0000-0000-000000000000"
    const val DEFAULT_NAME = "默认预设"

    const val ENTRY_USER_PROFILE = "userProfile"
    const val ENTRY_LONG_TERM_MEMORY = "longTermMemory"
    const val ENTRY_RUNTIME_CONTEXT = "runtimeContext"

    val DEFAULT_ORDER = listOf(
        "main",
        "personaDescription",
        "charDescription",
        "charPersonality",
        "scenario",
        ENTRY_USER_PROFILE,
        ENTRY_LONG_TERM_MEMORY,
        ENTRY_RUNTIME_CONTEXT,
        "dialogueExamples",
        "chatHistory",
        "jailbreak",
        GenUiInstructions.ENTRY_IDENTIFIER,
        PluginDevInstructions.ENTRY_IDENTIFIER,
    )

    // 唯一结构性槽位：chatHistory（聊天历史锚点）；其余条目均为可编辑/可拖拽普通内容块。
    val STRUCTURAL_MARKERS = setOf("chatHistory")

    // 退役的世界书槽位标识：外部 ST 预设导入时自动平滑过滤，不再带入空壳。
    val RETIRED_MARKER_IDS = setOf("worldInfoBefore", "worldInfoAfter")

    // 内置卡字段宏占位（单一权威源）
    val CARD_FIELD_MACRO = mapOf(
        "charDescription" to "{{description}}",
        "charPersonality" to "{{personality}}",
        "scenario" to "{{scenario}}",
        "personaDescription" to "{{persona}}",
        "dialogueExamples" to "{{mesExamplesRaw}}",
    )

    // 导入期 marker → 普通内容条目的转换面（StPresetMapper 消费）
    val CONTENT_MARKER_IDS: Set<String> = CARD_FIELD_MACRO.keys + setOf("main", "jailbreak")

    // 默认关闭的可选扩展项（其余内置显式槽位一律默认开启，内容为空时编译期自动省略零占位）
    private val DEFAULT_DISABLED = setOf(
        GenUiInstructions.ENTRY_IDENTIFIER,
        PluginDevInstructions.ENTRY_IDENTIFIER,
    )

    private val DEFAULT_ENABLED = DEFAULT_ORDER.filterNot { it in DEFAULT_DISABLED }.toSet()

    fun create(): TavernPreset = build(enabled = DEFAULT_ENABLED)

    fun createMinimal(): TavernPreset = build(enabled = DEFAULT_ENABLED)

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
        ENTRY_USER_PROFILE -> "{{profile_global}}\n\n{{profile_workspace}}\n\n{{profile_session}}"
        ENTRY_LONG_TERM_MEMORY -> "{{memory_global}}\n\n{{memory_workspace}}\n\n{{memory_session}}"
        ENTRY_RUNTIME_CONTEXT -> "{{executionEnvironment}}\n\n{{project_instructions}}\n\n{{skill}}"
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
        "dialogueExamples" -> "Chat Examples"
        "jailbreak" -> "Post-History Instructions"
        "chatHistory" -> "Chat History"
        "charDescription" -> "Char Description"
        "charPersonality" -> "Char Personality"
        "scenario" -> "Scenario"
        "personaDescription" -> "Persona Description"
        ENTRY_USER_PROFILE -> "用户画像"
        ENTRY_LONG_TERM_MEMORY -> "长期记忆"
        ENTRY_RUNTIME_CONTEXT -> "运行上下文"
        GenUiInstructions.ENTRY_IDENTIFIER -> GenUiInstructions.ENTRY_NAME
        PluginDevInstructions.ENTRY_IDENTIFIER -> PluginDevInstructions.ENTRY_NAME
        else -> identifier
    }
}
