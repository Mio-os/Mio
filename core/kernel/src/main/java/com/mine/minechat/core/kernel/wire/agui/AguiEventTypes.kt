package com.mine.minechat.core.kernel.wire.agui

// AG-UI 1.0 事件 type 字面量（宽容子集登记，方案 §3.2）：只登记本桥映射用到的出向型，
// 未映射的家族（STATE / SUBAGENT / ACTIVITY / RAW / CUSTOM）不登记也不合成（D6/D7/D8）。
// 本表 = 桥内 type 字面量单一权威，禁止在别处手写字面量；官方规范 = docs.ag-ui.com/spec/1.0。
object AguiEventTypes {

    // Runs and steps 家族（生产者强制面）。
    const val RUN_STARTED = "RUN_STARTED"
    const val RUN_FINISHED = "RUN_FINISHED"
    const val RUN_ERROR = "RUN_ERROR"
    const val STEP_STARTED = "STEP_STARTED"
    const val STEP_FINISHED = "STEP_FINISHED"

    // Text messages 家族（流式；START/END 括号由桥合成——内核只发 delta 事实）。
    const val TEXT_MESSAGE_START = "TEXT_MESSAGE_START"
    const val TEXT_MESSAGE_CONTENT = "TEXT_MESSAGE_CONTENT"
    const val TEXT_MESSAGE_END = "TEXT_MESSAGE_END"

    // Reasoning 家族（流式；同上合成）。
    const val REASONING_START = "REASONING_START"
    const val REASONING_CONTENT = "REASONING_CONTENT"
    const val REASONING_END = "REASONING_END"

    // Tool calls 家族（流式；内核事实 = 整段收齐后上报，ARGS 一次发全 + END 随发）。
    const val TOOL_CALL_START = "TOOL_CALL_START"
    const val TOOL_CALL_ARGS = "TOOL_CALL_ARGS"
    const val TOOL_CALL_END = "TOOL_CALL_END"
    const val TOOL_CALL_RESULT = "TOOL_CALL_RESULT"

    // RUN_FINISHED.outcome 取值：缺省 = 成功（规范明文「absent outcome means success」，
    // 故成功不显式发）；取消必须显式（规范：取消若靠后补，旧消费端会当成成功收完）。
    const val OUTCOME_CANCELLED = "cancelled"
}
