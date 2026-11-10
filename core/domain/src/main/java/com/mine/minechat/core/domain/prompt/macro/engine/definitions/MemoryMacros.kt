package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroAlias
import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry

// 记忆注入六宏（MineChat 原生扩展）：三级(session/assistant/global) × 两栏(综合记忆/用户画像)
// 池内容由管线经 dynamicMacros 注入；此处 handler 恒空串仅作未注入时兜底；camelCase 为可见别名
internal fun registerMemoryMacros(registry: MacroRegistry) {

    // 综合记忆栏
    registry.registerMacro("memory_session", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("memorySession")),
        handler = { it.env.dynamicMacros["memory_session"].stringValue() },
    ))
    registry.registerMacro("memory_assistant", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("memoryAssistant")),
        handler = { it.env.dynamicMacros["memory_assistant"].stringValue() },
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
    registry.registerMacro("profile_assistant", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("profileAssistant")),
        handler = { it.env.dynamicMacros["profile_assistant"].stringValue() },
    ))
    registry.registerMacro("profile_global", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("profileGlobal")),
        handler = { it.env.dynamicMacros["profile_global"].stringValue() },
    ))
}

// 动态宏值 → 字符串（缺省空串；SkillMacros 同款复用）
internal fun com.mine.minechat.core.domain.prompt.macro.engine.DynamicMacroValue?.stringValue(): String =
    (this as? com.mine.minechat.core.domain.prompt.macro.engine.DynamicMacroStringValue)?.value ?: ""
