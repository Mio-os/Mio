package com.mine.minechat.core.model

/**
 * **执行模式 = Run 的执行器路由**（方案 → `design/功能/流程编排/方案.md` §3；D5 铁律）。
 *
 * 路线**只由它决定**，永不从「绑没绑流程图」推导——「绑了流程图就自动切流程模式」属被
 * 铁律明令禁止的隐式推导（[PromptMode] 第 5 条护栏的同款场景，第二次出现）。
 *
 * - [FREE]：自由模式 = 现行 `AgentLoop`（LLM 逐步自主决定工具与收口）；
 * - [FLOW]：流程模式 = 第二执行器 `WorkflowEngine` 按用户资产「流程图」（[FlowGraph]）按图执行。
 *
 * ⚠ **两值封顶，禁止第三档**。[DEFAULT] 永久固定 FREE——保险丝，禁改。
 * M0（资产与路由期）：FLOW 可选可存但引擎未接——发送链路以可读错误回绝（方案 M0/T0.5）。
 */
enum class RunMode {
    FREE, FLOW;

    companion object {
        /** 永久默认档：FREE（保险丝，见类 KDoc；禁改）。 */
        val DEFAULT: RunMode = FREE

        /** 库列 / payload 字符串 → 枚举：未知 / 空 / null 一律回退 [DEFAULT]（同 [PromptMode.ofColumn] 口径）。 */
        fun ofColumn(raw: String?): RunMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DEFAULT
    }
}
