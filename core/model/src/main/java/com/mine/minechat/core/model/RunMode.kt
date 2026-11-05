package com.mine.minechat.core.model

// 执行模式 = Run 的执行器路由：FREE=自由模式（AgentLoop），FLOW=流程模式（WorkflowEngine 按图执行）
// 路线只由它决定，永不从「绑没绑流程图」推导；两值封顶，DEFAULT 永久固定 FREE（保险丝，禁改）
enum class RunMode {
    FREE, FLOW;

    companion object {
        // 永久默认档：FREE（保险丝，禁改）
        val DEFAULT: RunMode = FREE

        // 库列 / payload 字符串 → 枚举：未知 / 空 / null 一律回退 DEFAULT
        fun ofColumn(raw: String?): RunMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DEFAULT
    }
}
