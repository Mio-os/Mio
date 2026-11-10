package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry

// 技能目录注入宏（MineChat 原生扩展，#72 M6 L1）：{{skill}} = 全部技能的「名字：描述」目录行（按序），
// 只承载分流描述不承载正文——正文命中后由 skill 工具按需加载。
// 池内容由管线经 dynamicMacros 注入（ChatPromptAssembler suspend 侧预取）；
// 此处 handler 恒空串仅作未注入时兜底；不摆位不注入 = 零隐式注入（同记忆六宏纪律）。
internal fun registerSkillMacros(registry: MacroRegistry) {
    registry.registerMacro("skill", MacroDefinitionOptions(
        handler = { it.env.dynamicMacros["skill"].stringValue() },
    ))
}
