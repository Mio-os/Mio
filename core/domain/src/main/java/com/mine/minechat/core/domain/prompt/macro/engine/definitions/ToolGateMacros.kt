package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroAlias
import com.mine.minechat.core.domain.prompt.macro.engine.MacroCoercion
import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry
import com.mine.minechat.core.domain.prompt.macro.engine.MacroUnnamedArgDef
import com.mine.minechat.core.domain.prompt.macro.engine.UnnamedArgsDefs

// 工具门禁宏（MineChat 原生扩展，2026-11-14）：与 ZCode session_guidance 的「查证式声明」对齐。
//
// ZCode 的纪律是**只在真实注册表上成立才说**——`ContextBuilder` 用 runtime 当下的工具表
// （guidanceToolNames）门控每一句能力指引；理由写在 builder.ts 原注释里：宣称一个不存在的工具
// 只会让模型相信自己有一个没有的工具。MineChat 的对等形态 = 预设里写「用 workenv_glob 找文件」
// 时先问一句「这一步真有 workenv_glob 吗」。
//
// 设计红线（与「工具描述不进 system」「{{tools}} 全量镜像不做」一脉）：
// - 值只有布尔，**不承载任何工具名清单/schema/审批档位**——文本与摆位仍归用户（Agent形态 D7）。
// - 取值源 = 当前步真实工具表（常驻 ∪ search_tools 已揭示），故揭示那一刻门禁自动打开。
// - 工具名大小写不敏感（注册表查找同律）；空参数 / 未注入 = ''（假值 ⇒ {{if}} 走 else 分支）。
internal fun registerToolGateMacros(registry: MacroRegistry) {

    // {{hasTool::name}} —— 该工具在本步可调用 ⇒ "true"；否则 ''（可作 {{if}} 条件直接消费）
    registry.registerMacro("hasTool", MacroDefinitionOptions(
        aliases = listOf(MacroAlias("hasToolName")),
        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "name"))),
        handler = { ctx ->
            val name = MacroCoercion.jsTrim(ctx.unnamedArgs.getOrNull(0) ?: "")
            if (name.isEmpty()) "" else if (ctx.env.toolNames.contains(name.lowercase())) "true" else ""
        },
    ))
}
