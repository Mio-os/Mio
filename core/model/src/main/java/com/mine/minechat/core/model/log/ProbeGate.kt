package com.mine.minechat.core.model.log

// 取证探针全局唯一开关（全仓无第二闸）：false = 探针静默 + 测量工具不起，true = 恢复取证
// 用 val（非 const）避免编译器 unreachable 告警；翻转 = 改值重编译，无需动调用点
object ProbeGate {

    // 全局唯一开关（贴底首滑跳变案 2026-11-11 结案，回落 false；再开 = 改值重编译）
    val ON: Boolean = false
}
