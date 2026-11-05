package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroAlias
import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroEnvSettings
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry

// Instruct / 系统提示词宏：ST instruct-macros.js 移植，注册顺序与门控照 ST 原样
internal fun registerInstructMacros(registry: MacroRegistry) {

    val instEnabled: (MacroEnvSettings) -> Boolean = { it.instructEnabled }
    val sysEnabled: (MacroEnvSettings) -> Boolean = { it.syspromptEnabled }

    registerSimple(registry, listOf("instructStoryStringPrefix"), { it.instruct.storyStringPrefix }, instEnabled)
    registerSimple(registry, listOf("instructStoryStringSuffix"), { it.instruct.storyStringSuffix }, instEnabled)
    registerSimple(registry, listOf("instructUserPrefix", "instructInput"), { it.instruct.inputSequence }, instEnabled)
    registerSimple(registry, listOf("instructUserSuffix"), { it.instruct.inputSuffix }, instEnabled)
    registerSimple(registry, listOf("instructAssistantPrefix", "instructOutput"), { it.instruct.outputSequence }, instEnabled)
    registerSimple(registry, listOf("instructAssistantSuffix", "instructSeparator"), { it.instruct.outputSuffix }, instEnabled)
    registerSimple(registry, listOf("instructSystemPrefix"), { it.instruct.systemSequence }, instEnabled)
    registerSimple(registry, listOf("instructSystemSuffix"), { it.instruct.systemSuffix }, instEnabled)
    registerSimple(registry, listOf("instructFirstAssistantPrefix", "instructFirstOutputPrefix"),
        { s -> s.instruct.firstOutputSequence.ifEmpty { s.instruct.outputSequence } }, instEnabled)
    registerSimple(registry, listOf("instructLastAssistantPrefix", "instructLastOutputPrefix"),
        { s -> s.instruct.lastOutputSequence.ifEmpty { s.instruct.outputSequence } }, instEnabled)
    registerSimple(registry, listOf("instructStop"), { it.instruct.stopSequence }, instEnabled)
    registerSimple(registry, listOf("instructUserFiller"), { it.instruct.userAlignmentMessage }, instEnabled)
    registerSimple(registry, listOf("instructSystemInstructionPrefix"), { it.instruct.lastSystemSequence }, instEnabled)
    registerSimple(registry, listOf("instructFirstUserPrefix", "instructFirstInput"),
        { s -> s.instruct.firstInputSequence.ifEmpty { s.instruct.inputSequence } }, instEnabled)
    registerSimple(registry, listOf("instructLastUserPrefix", "instructLastInput"),
        { s -> s.instruct.lastInputSequence.ifEmpty { s.instruct.inputSequence } }, instEnabled)

    // {{defaultSystemPrompt}}（别名 instructSystem / instructSystemPrompt）
    registerSimple(registry, listOf("defaultSystemPrompt", "instructSystem", "instructSystemPrompt"),
        { it.syspromptContent }, sysEnabled)

    // {{systemPrompt}} —— 自定义系统提示，优先角色卡主提示
    registry.registerMacro("systemPrompt", MacroDefinitionOptions(
        handler = { ctx ->
            val s = ctx.env.settings
            when {
                !s.syspromptEnabled -> ""
                s.preferCharacterPrompt && ctx.env.character.charPrompt.isNotEmpty() ->
                    ctx.env.character.charPrompt
                else -> s.syspromptContent // ?? '' 由字段默认值覆盖
            }
        },
    ))

    // 恒启用对：exampleSeparator / chatStart
    registerSimple(registry, listOf("exampleSeparator", "chatSeparator"), { it.exampleSeparator }, { true })
    registerSimple(registry, listOf("chatStart"), { it.chatStart }, { true })
}

// ST registerSimple 壳：names[0] 主名 + 其余别名，isEnabled 门控取值
private fun registerSimple(
    registry: MacroRegistry,
    names: List<String>,
    getValue: (MacroEnvSettings) -> String,
    isEnabled: (MacroEnvSettings) -> Boolean,
) {
    registry.registerMacro(
        names[0],
        MacroDefinitionOptions(
            aliases = names.drop(1).map { MacroAlias(it) }.takeIf { it.isNotEmpty() },
            handler = { ctx ->
                val settings = ctx.env.settings
                if (isEnabled(settings)) getValue(settings) else ""
            },
        ),
    )
}
