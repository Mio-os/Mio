package com.mine.minechat.feature.chat

import org.koin.core.context.GlobalContext

/**
 * 进程级接线（定时唤醒 / 事件喂回）的**懒启动口**。
 *
 * 这三件原先 `createdAtStart = true`：`startKoin` 期就把整张 Chat 图（`ChatGenerationHost` →
 * `ToolCatalog` → `WorkEnvEngine` / `SessionRecorder` / 主题镜像 SP…）拉进主线程构造——冷启动白付
 * 一大截（StrictMode P1-1 实测 20+ 条主线程盘读全落在 Koin 构造栈里）。改为**首个聊天页进场时**启动：
 * 宿主本来就该在首帧 VM 创建时才求值（见 ChatModule 的「六件套必须继续 Lazy」注释），且这三条接线
 * 只在聊天页可见时才有意义——`ScheduleWiring` 对非当前会话的唤醒本就丢弃重试，事件喂回也只在会话
 * 空闲时 drain，晚一个首帧不改变任何可观测语义。
 *
 * 幂等；测试 / Preview 无 Koin 上下文时静默跳过。
 */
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
