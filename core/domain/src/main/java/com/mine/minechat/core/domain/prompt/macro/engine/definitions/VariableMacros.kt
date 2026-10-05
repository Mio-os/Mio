package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroAlias
import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry
import com.mine.minechat.core.domain.prompt.macro.engine.MacroUnnamedArgDef
import com.mine.minechat.core.domain.prompt.macro.engine.MacroValueType
import com.mine.minechat.core.domain.prompt.macro.engine.UnnamedArgsDefs

/**
 * 变量宏 —— ST `definitions/variable-macros.js` 移植（方案 §3）。
 *
 * 注册顺序逐字节对照 ST：setvar → addvar → incvar → decvar → getvar → hasvar → deletevar
 * → setglobalvar → addglobalvar → incglobalvar → decglobalvar → getglobalvar → hasglobalvar
 * → deleteglobalvar。仓库：局部 = ST ctx.variables.local（chat_metadata.variables），
 * 全局 = ctx.variables.global；此处挂 MacroEnv.variables（调用方注入）。数值语义（缺失→''、
 * 数值串→Double、add 三分支、inc/dec=±1）收敛于 MacroVariableStore（阶段 3 已移植），
 * handler 返回值一律经 ctx.normalize（Double → jsToString）。
 * deletevar 系：del + '' **无 warning**（ST :152-155 逐字复核，MacroVariables.kt KDoc
 * 括注「定义层记录 warning」系误植 —— 源码为准）。
 * 别名 varexists/flushvar/globalvarexists/flushglobalvar 均 visible 默认（legacy 兼容）。
 */
internal fun registerVariableMacros(registry: MacroRegistry) {

    // ---- 局部变量（ST ctx.variables.local）----

    // {{setvar::name::value}} -> ''
    registry.registerMacro("setvar", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(NAME_ARG, VALUE_ARG)),
        handler = { ctx ->
            ctx.env.variables.local.set(ctx.unnamedArgs[0], ctx.unnamedArgs[1])
            ""
        },
    ))

    // {{addvar::name::value}} -> ''（数值加/JSON 数组 push/字符串拼接由 store.add 分支）
    registry.registerMacro("addvar", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(NAME_ARG, VALUE_ARG)),
        handler = { ctx ->
            ctx.env.variables.local.add(ctx.unnamedArgs[0], ctx.unnamedArgs[1])
            ""
        },
    ))

    // {{incvar::name}} -> 新值
    registry.registerMacro("incvar", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(NAME_ARG)),
        handler = { ctx -> ctx.normalize(ctx.env.variables.local.inc(ctx.unnamedArgs[0])) },
    ))

    // {{decvar::name}} -> 新值
    registry.registerMacro("decvar", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(NAME_ARG)),
        handler = { ctx -> ctx.normalize(ctx.env.variables.local.dec(ctx.unnamedArgs[0])) },
    ))

    // {{getvar::name}} -> 值（缺失 → ''）
    registry.registerMacro("getvar", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(NAME_ARG)),
        handler = { ctx -> ctx.normalize(ctx.env.variables.local.get(ctx.unnamedArgs[0])) },
    ))

    // {{hasvar::name}} -> 'true'/'false'（键存在性，不看值）
    registry.registerMacro("hasvar", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("varexists")),
        unnamedArgs = UnnamedArgsDefs(listOf(NAME_ARG)),
        handler = { ctx -> if (ctx.env.variables.local.has(ctx.unnamedArgs[0])) "true" else "false" },
    ))

    // {{deletevar::name}} -> ''
    registry.registerMacro("deletevar", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("flushvar")),
        unnamedArgs = UnnamedArgsDefs(listOf(NAME_ARG)),
        handler = { ctx ->
            ctx.env.variables.local.del(ctx.unnamedArgs[0])
            ""
        },
    ))

    // ---- 全局变量（ST ctx.variables.global，语义同局部）----

    // {{setglobalvar::name::value}} -> ''
    registry.registerMacro("setglobalvar", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(NAME_ARG, VALUE_ARG)),
        handler = { ctx ->
            ctx.env.variables.global.set(ctx.unnamedArgs[0], ctx.unnamedArgs[1])
            ""
        },
    ))

    // {{addglobalvar::name::value}} -> ''
    registry.registerMacro("addglobalvar", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(NAME_ARG, VALUE_ARG)),
        handler = { ctx ->
            ctx.env.variables.global.add(ctx.unnamedArgs[0], ctx.unnamedArgs[1])
            ""
        },
    ))

    // {{incglobalvar::name}} -> 新值
    registry.registerMacro("incglobalvar", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(NAME_ARG)),
        handler = { ctx -> ctx.normalize(ctx.env.variables.global.inc(ctx.unnamedArgs[0])) },
    ))

    // {{decglobalvar::name}} -> 新值
    registry.registerMacro("decglobalvar", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(NAME_ARG)),
        handler = { ctx -> ctx.normalize(ctx.env.variables.global.dec(ctx.unnamedArgs[0])) },
    ))

    // {{getglobalvar::name}} -> 值
    registry.registerMacro("getglobalvar", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(NAME_ARG)),
        handler = { ctx -> ctx.normalize(ctx.env.variables.global.get(ctx.unnamedArgs[0])) },
    ))

    // {{hasglobalvar::name}} -> 'true'/'false'
    registry.registerMacro("hasglobalvar", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("globalvarexists")),
        unnamedArgs = UnnamedArgsDefs(listOf(NAME_ARG)),
        handler = { ctx -> if (ctx.env.variables.global.has(ctx.unnamedArgs[0])) "true" else "false" },
    ))

    // {{deleteglobalvar::name}} -> ''
    registry.registerMacro("deleteglobalvar", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("flushglobalvar")),
        unnamedArgs = UnnamedArgsDefs(listOf(NAME_ARG)),
        handler = { ctx ->
            ctx.env.variables.global.del(ctx.unnamedArgs[0])
            ""
        },
    ))
}

/** ST name 参数（type: MacroValueType.STRING 显式，照 ST 定义）。 */
private val NAME_ARG = MacroUnnamedArgDef(name = "name", type = listOf(MacroValueType.STRING))

/** ST value 参数（type: [STRING, NUMBER]）。 */
private val VALUE_ARG = MacroUnnamedArgDef(name = "value", type = listOf(MacroValueType.STRING, MacroValueType.NUMBER))
