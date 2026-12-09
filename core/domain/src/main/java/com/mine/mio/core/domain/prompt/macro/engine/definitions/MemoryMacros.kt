package com.mine.mio.core.domain.prompt.macro.engine.definitions

import com.mine.mio.core.domain.prompt.macro.engine.MacroAlias
import com.mine.mio.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.mio.core.domain.prompt.macro.engine.MacroRegistry

// 记忆注入六宏（Mio 原生扩展）：三级(session/workspace/global) × 两栏(综合记忆/用户画像)
// 保留 memory_assistant / profile_assistant 别名指向 workspace 池，确保旧预设无缝平滑。
internal fun registerMemoryMacros(registry: MacroRegistry) {

    // 综合记忆栏
    registry.registerMacro("memory_session", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("memorySession")),
        handler = { it.env.dynamicMacros["memory_session"].stringValue() },
    ))
    registry.registerMacro("memory_workspace", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("memoryWorkspace"), MacroAlias("memory_assistant"), MacroAlias("memoryAssistant")),
        handler = {
            it.env.dynamicMacros["memory_workspace"].stringValue()
                .ifEmpty { it.env.dynamicMacros["memory_assistant"].stringValue() }
        },
    ))
    registry.registerMacro("memory_global", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("memoryGlobal")),
        handler = { it.env.dynamicMacros["memory_global"].stringValue() },
    ))

    // 用户画像栏
    registry.registerMacro("profile_session", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("profileSession")),
        handler = { it.env.dynamicMacros["profile_session"].stringValue() },
    ))
    registry.registerMacro("profile_workspace", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("profileWorkspace"), MacroAlias("profile_assistant"), MacroAlias("profileAssistant")),
        handler = {
            it.env.dynamicMacros["profile_workspace"].stringValue()
                .ifEmpty { it.env.dynamicMacros["profile_assistant"].stringValue() }
        },
    ))
    registry.registerMacro("profile_global", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("profileGlobal")),
        handler = { it.env.dynamicMacros["profile_global"].stringValue() },
    ))
}

// 动态宏值 → 字符串（缺省空串；SkillMacros 同款复用）
internal fun com.mine.mio.core.domain.prompt.macro.engine.DynamicMacroValue?.stringValue(): String =
    (this as? com.mine.mio.core.domain.prompt.macro.engine.DynamicMacroStringValue)?.value ?: ""
