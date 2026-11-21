package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry
import com.mine.minechat.core.domain.prompt.macro.engine.MacroDefinitionOptions
import kotlin.random.Random

// 内建宏总装配：按 ST macro-system.js 顺序注册七组宏 + MineChat 扩展
//（记忆六宏 + 技能目录宏 + 工具门禁宏）
// random 为 roll/random 宏注入的随机源（测试可传固定种子）
fun registerBuiltinMacros(registry: MacroRegistry, random: Random = Random.Default) {
    registerCoreMacros(registry, random)
    registerEnvMacros(registry)
    registerStateMacros(registry)
    registerChatMacros(registry)
    registerTimeMacros(registry)
    registerVariableMacros(registry)
    registerInstructMacros(registry)
    registerMemoryMacros(registry)
    registerSkillMacros(registry)
    registerToolGateMacros(registry)
    for (name in listOf("cwd", "executionEnvironment", "project_instructions", "project_agents", "project_claude", "project_gemini")) {
        registry.registerMacro(name, MacroDefinitionOptions(handler = { "" }))
    }
}
