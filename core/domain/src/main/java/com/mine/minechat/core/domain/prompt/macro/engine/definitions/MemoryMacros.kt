package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroAlias
import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry

/**
 * 记忆注入宏（MineChat 原生扩展，非 ST 四件套；三级 × 两栏 = 6 个）。
 *
 * | 宏 | 内容 |
 * |---|---|
 * | `{{memory_session}}` / `{{memory_assistant}}` / `{{memory_global}}` | 该级**综合记忆**常驻池 |
 * | `{{profile_session}}` / `{{profile_assistant}}` / `{{profile_global}}` | 该级**用户画像**常驻池 |
 *
 * 池内容由管线在组装前算好、经 `MacroEnv.dynamicMacros` 注入（键 = 宏名 lowercase）——
 * 与 `{{input}}` 同款机制（[MacroEngine]/[TavernMacroResolver] 见 `dynamicMacros` 映射）。
 * 本处注册的 handler 恒空串，**只作未注入时的兜底**：管线没算池子（简单路线未接线、
 * 单测直接构造 resolver）时宏展开为空，而不是保留 `{{memory_global}}` 原文。
 *
 * 空池语义 = 该级该栏无常驻文件 → 展开为空串（由预设的丢空步骤决定整条消息是否保留）。
 *
 * 命名：snake_case 为主名（对齐 ST `char_version` / `idle_duration` 惯例），
 * camelCase 作可见别名（两套都收，用户怎么写都行）。
 */
internal fun registerMemoryMacros(registry: MacroRegistry) {

    // ── 综合记忆栏 ──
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

    // ── 用户画像栏 ──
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

/** 动态宏值 → 字符串（缺省空串；非字符串形态不在此列，本组宏只吃 [DynamicMacroStringValue]）。 */
private fun com.mine.minechat.core.domain.prompt.macro.engine.DynamicMacroValue?.stringValue(): String =
    (this as? com.mine.minechat.core.domain.prompt.macro.engine.DynamicMacroStringValue)?.value ?: ""
