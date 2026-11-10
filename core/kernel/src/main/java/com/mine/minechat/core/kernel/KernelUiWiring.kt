package com.mine.minechat.core.kernel

// 内核 UI 缝接线钩（#81 服务化 T9.4，D2）：内核实例由 app 壳装配（standalone，解析链不穿 feature:chat），
// executor 与会话生命周期接线在主 UI 宿主的装配面（wireKernelFacade——writer/sessions/runner 是宿主内部件）。
// 外部面（AppFunctions / ADB / 任何提交方）经本钩取内核：ensureWired() 拉起主宿主完成接线后返回内核——
// 冷调可用性与旧形态（get<AgentKernel> 即拉宿主）逐字一致。
fun interface KernelUiWiring {
    /** 确保 UI 缝接线完成（宿主 wireKernelFacade：executor + 会话生命周期六函数）并返回内核。 */
    fun ensureWired(): AgentKernel
}
