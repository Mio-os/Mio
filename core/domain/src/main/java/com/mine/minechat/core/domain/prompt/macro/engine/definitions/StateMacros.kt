package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry
import com.mine.minechat.core.domain.prompt.macro.engine.MacroUnnamedArgDef
import com.mine.minechat.core.domain.prompt.macro.engine.UnnamedArgsDefs

// 运行态宏：lastGenerationType 由调用方注入 MacroEnv；hasExtension 无 ST 扩展机制恒 'false'
internal fun registerStateMacros(registry: MacroRegistry) {

    registry.registerMacro("lastGenerationType", MacroDefinitionOptions(
        handler = { it.env.lastGenerationType },
    ))

    registry.registerMacro("hasExtension", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "extensionName"))),
        handler = { "false" },
    ))
}
