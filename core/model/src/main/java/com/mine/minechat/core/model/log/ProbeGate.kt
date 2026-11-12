package com.mine.minechat.core.model.log

// 取证探针全局唯一开关（全仓无第二闸）：false = 探针静默 + 测量工具不起，true = 恢复取证
// 用 val（非 const）避免编译器 unreachable 告警；翻转 = 改值重编译，无需动调用点
object ProbeGate {

    // 全局唯一开关（VIVO iQOO13 侧滑返回失灵案 2026-11-13 取证开闸；结案回落 false）
    val ON: Boolean = true
}
