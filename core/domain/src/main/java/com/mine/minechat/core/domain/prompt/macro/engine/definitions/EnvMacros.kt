package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroAlias
import com.mine.minechat.core.domain.prompt.macro.engine.MacroCoercion
import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry
import com.mine.minechat.core.domain.prompt.macro.engine.MacroUnnamedArgDef
import com.mine.minechat.core.domain.prompt.macro.engine.MacroValueType
import com.mine.minechat.core.domain.prompt.macro.engine.UnnamedArgsDefs

// 环境/名称/角色卡宏 —— ST env-macros.js 移植
// 字段缺省由 MacroEnv 字段默认值 '' 覆盖；isMobile 恒 "true"（MineChat 即移动环境）
internal fun registerEnvMacros(registry: MacroRegistry) {

    // 名称系（MacroEnv.names）
    registry.registerMacro("user", MacroDefinitionOptions(handler = { it.env.names.user }))
    registry.registerMacro("char", MacroDefinitionOptions(handler = { it.env.names.char }))
    registry.registerMacro("group", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("charIfNotGroup", visible = false)),
        handler = { it.env.names.group },
    ))
    registry.registerMacro("groupNotMuted", MacroDefinitionOptions(handler = { it.env.names.groupNotMuted }))
    registry.registerMacro("notChar", MacroDefinitionOptions(handler = { it.env.names.notChar }))

    // 角色卡字段（MacroEnv.character）
    registry.registerMacro("charPrompt", MacroDefinitionOptions(handler = { it.env.character.charPrompt }))
    registry.registerMacro("charInstruction", MacroDefinitionOptions(handler = { it.env.character.charInstruction }))
    registry.registerMacro("charDescription", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("description")),
        handler = { it.env.character.description },
    ))
    registry.registerMacro("charPersonality", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("personality")),
        handler = { it.env.character.personality },
    ))
    registry.registerMacro("charScenario", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("scenario")),
        handler = { it.env.character.scenario },
    ))
    registry.registerMacro("persona", MacroDefinitionOptions(handler = { it.env.character.persona }))
    registry.registerMacro("mesExamplesRaw", MacroDefinitionOptions(handler = { it.env.character.mesExamplesRaw }))

    // {{mesExamples}} —— parseMesExamples(raw).join('')（isInstruct 恒 false，见文件头）
    registry.registerMacro("mesExamples", MacroDefinitionOptions(
        handler = { ctx ->
            val raw = ctx.env.character.mesExamplesRaw
            if (raw.isEmpty()) {
                "" // !raw → ''
            } else {
                val parsed = parseMesExamples(raw)
                if (parsed.isEmpty()) "" else parsed.joinToString("")
            }
        },
    ))

    registry.registerMacro("charDepthPrompt", MacroDefinitionOptions(handler = { it.env.character.charDepthPrompt }))
    registry.registerMacro("charCreatorNotes", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("creatorNotes")),
        handler = { it.env.character.creatorNotes },
    ))

    // {{charFirstMessage::index}} —— 0（缺省）= 主问候；i≥1 → alternateGreetings[i-1]（越界/负 → ''）
    registry.registerMacro("charFirstMessage", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("greeting")),
        unnamedArgs = UnnamedArgsDefs(listOf(
            MacroUnnamedArgDef(name = "index", optional = true, defaultValue = "0", type = listOf(MacroValueType.INTEGER)),
        )),
        handler = { ctx ->
            val i = MacroCoercion.jsToNumber(ctx.unnamedArgs.getOrNull(0) ?: "0") // Number(index ?? 0)
            if (i == 0.0) {
                ctx.env.character.firstMessage
            } else {
                ctx.env.character.alternateGreetings.getOrNull(i.toInt() - 1) ?: "" // [i-1] ?? ''
            }
        },
    ))

    // {{charVersion}}（legacy 别名 version / char_version 均 hidden）
    registry.registerMacro("charVersion", MacroDefinitionOptions(
        aliases = listOf(
            MacroAlias("version", visible = false),
            MacroAlias("char_version", visible = false),
        ),
        handler = { it.env.character.version },
    ))

    // 系统 / 设备
    registry.registerMacro("model", MacroDefinitionOptions(handler = { it.env.system.model }))
    registry.registerMacro("original", MacroDefinitionOptions(
        handler = { ctx ->
            ctx.env.functions.original?.invoke()
                ?: throw IllegalStateException("env.functions.original is not a function") // JS TypeError 同路
        },
    ))
    registry.registerMacro("isMobile", MacroDefinitionOptions(handler = { "true" }))
}

// ST parseMesExamples：按 <START> 切块，每块前置 heading + trim + '\n'
private fun parseMesExamples(examplesStr: String): List<String> {
    if (examplesStr.isEmpty() || examplesStr == "<START>") return emptyList()
    var str = examplesStr
    if (!str.startsWith("<START>")) {
        str = "<START>\n" + MacroCoercion.jsTrim(str)
    }
    val blockHeading = "<START>\n"
    return str.split(START_SPLIT).drop(1).map { blockHeading + MacroCoercion.jsTrim(it) + "\n" }
}

// ST /<START>/gi
private val START_SPLIT = Regex("<START>", RegexOption.IGNORE_CASE)
