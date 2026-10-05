package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry
import com.mine.minechat.core.domain.prompt.macro.engine.MacroUnnamedArgDef
import com.mine.minechat.core.domain.prompt.macro.engine.UnnamedArgsDefs

/**
 * 运行态宏 —— ST `definitions/state-macros.js` 移植（方案 §10.6/D9=B）。
 *
 * lastGenerationType：ST 为模块级变量 + eventSource 事件跟踪（GENERATION_STARTED 记
 * type||'normal'，CHAT_CHANGED 清空）；此处由调用方注入 MacroEnv.lastGenerationType
 * （缺省 ''，阶段 6 门面接线生成事件）。ensureLastGenerationTypeTracking 事件挂接
 * 为 ST 全局态细节，实例化引擎不适用（结构适配）。
 * hasExtension：String(findExtension()?.enabled ?? false) —— MineChat 无 ST 扩展机制
 * → 恒 'false'（§10.6 桩）。
 */
internal fun registerStateMacros(registry: MacroRegistry) {

    registry.registerMacro("lastGenerationType", MacroDefinitionOptions(
        handler = { it.env.lastGenerationType },
    ))

    registry.registerMacro("hasExtension", MacroDefinitionOptions(
        unnamedArgs = UnnamedArgsDefs(listOf(MacroUnnamedArgDef(name = "extensionName"))),
        handler = { "false" },
    ))
}
