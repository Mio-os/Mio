package com.mine.mio.core.domain.prompt.macro.engine.definitions

import com.mine.mio.core.domain.prompt.macro.engine.MacroAlias
import com.mine.mio.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.mio.core.domain.prompt.macro.engine.MacroRegistry

// 记忆注入四宏（Mio 原生扩展）：两层（workspace / global）× 两栏（综合记忆 / 用户画像）。
internal fun registerMemoryMacros(registry: MacroRegistry) {

    // 综合记忆栏
    registry.registerMacro("memory_workspace", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("memoryWorkspace")),
        handler = { it.env.dynamicMacros["memory_workspace"].stringValue() },
    ))
    registry.registerMacro("memory_global", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("memoryGlobal")),
        handler = { it.env.dynamicMacros["memory_global"].stringValue() },
    ))

    // 用户画像栏
    registry.registerMacro("profile_workspace", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("profileWorkspace")),
        handler = { it.env.dynamicMacros["profile_workspace"].stringValue() },
    ))
    registry.registerMacro("profile_global", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("profileGlobal")),
        handler = { it.env.dynamicMacros["profile_global"].stringValue() },
    ))
}

// 动态宏值 → 字符串（缺省空串；SkillMacros 同款复用）
internal fun com.mine.mio.core.domain.prompt.macro.engine.DynamicMacroValue?.stringValue(): String =
    (this as? com.mine.mio.core.domain.prompt.macro.engine.DynamicMacroStringValue)?.value ?: ""
