package com.mine.minechat.core.domain.prompt.macro.engine.definitions

import com.mine.minechat.core.domain.prompt.macro.engine.MacroRegistry
import kotlin.random.Random

/**
 * 内建宏总装配 —— ST `macro-system.js` initRegisterMacros 移植（方案 §6 阶段 4）。
 *
 * 注册顺序与 ST 逐一对应（:67-83）：core → env → state → chat → time → variable → instruct。
 * ST 的全局单例注册改为**实例注入**（registry 显式入参，测试隔离 + 阶段 6 门面装配）；
 * [random] 注入 roll/random 宏的随机源（ST 用 Math.random/seedrandom(entropy:true) 非确定，
 * harness 传固定种子确定性对拍 —— R-12 性质等价；{{pick}} 自有种子链不消费此参数）。
 *
 * 末位 [registerMemoryMacros] = MineChat 原生扩展（记忆注入六宏）；ST 无对应物，排在七组之后
 * 以保持 ST 对拍序列逐项不变。
 */
fun registerBuiltinMacros(registry: MacroRegistry, random: Random = Random.Default) {
    registerCoreMacros(registry, random)
    registerEnvMacros(registry)
    registerStateMacros(registry)
    registerChatMacros(registry)
    registerTimeMacros(registry)
    registerVariableMacros(registry)
    registerInstructMacros(registry)
    registerMemoryMacros(registry)
}
