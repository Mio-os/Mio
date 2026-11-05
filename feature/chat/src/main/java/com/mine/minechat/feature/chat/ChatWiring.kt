package com.mine.minechat.feature.chat

import org.koin.core.context.GlobalContext

// 进程级接线（定时唤醒 / 事件喂回）的懒启动口：首个聊天页进场时才启动，避免冷启动期拉起整张 Chat 图；
// 幂等；测试 / Preview 无 Koin 上下文时静默跳过。
internal object ChatWiring {

    private var started = false

    fun ensureStarted() {
        if (started) return
        val koin = GlobalContext.getOrNull() ?: return
        started = true
        koin.get<ScheduleRuntime>()
        koin.get<ScheduleWiring>()
        koin.get<AgentEventWiring>()
    }
}
