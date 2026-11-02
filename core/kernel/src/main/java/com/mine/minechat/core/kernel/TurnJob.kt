package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.AgentLoopListener

/**
 * 一次运行的**可调度作业**（P1→P7）：持有要执行的代码块。
 *
 * P7 起有两条路：
 * - 旧路（闭包）：`submit(RunRequest(TurnJob { listener -> ... }))` — feature 内部使用
 * - 新路（数据）：`submit(TurnRequest)` — 内核调注入的 [TurnExecutor]，外部可序列化
 *
 * 两条路共用同一份调度（排队/串行/取消/observe/持久化）。
 */
data class TurnJob(val block: suspend (AgentLoopListener) -> Unit)
