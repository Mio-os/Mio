package com.mine.minechat.feature.chat

import org.koin.core.context.GlobalContext

/**
 * 进程级接线（定时唤醒 / 事件喂回）的**懒启动口**。
 *
 * 这两件原先 `createdAtStart = true`：`startKoin` 期就把整张 Chat 图（`ChatGenerationHost` →
 * `ToolCatalog` → `WorkEnvEngine` / `SessionRecorder` / 主题镜像 SP…）拉进主线程构造——冷启动白付
 * 一大截（StrictMode P1-1 实测 20+ 条主线程盘读全落在 Koin 构造栈里）。改为**首个聊天页进场时**启动：
 * 宿主本来就该在首帧 VM 创建时才求值（见 ChatModule 的「六件套必须继续 Lazy」注释）。
 *
 * T1.6 起投递语义已变（`ScheduleWiring` / `AgentEventWiring` 统一走内核，不再看「会话是否在屏」），
 * 但**启动时机仍是页面触发**：进程起来后一次都没进过聊天页时，定时与后台事件不会投递。
 * 这是懒启动的已知边界（P2 若要真后台唤醒，应把两条接线的启动点上提到 app 级）。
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
