package com.mine.minechat.core.domain.automation

// 自动化事件端口（2026-11-09 通用任务系统重构 D1）：框架各处状态变迁只发事件，
// 不关心谁在听——编排器订阅总线派发所有命中的启用任务（记忆沉淀 = 注册的一条 SYSTEM 任务，
// 六路直连触发退役）。payload = 事件上下文（如 sessionId），只透传给 runner。
// 实现在 core:automation 的 AutomationEventBus；feature 层经本端口注入，不引 core:automation。
interface AutomationEventPort {
    fun emit(event: String, payload: String? = null)

    fun turnCommitted(sessionId: String, replyId: String) = emit(com.mine.minechat.core.model.AutomationEvent.TURN_FINISHED, sessionId)
}
