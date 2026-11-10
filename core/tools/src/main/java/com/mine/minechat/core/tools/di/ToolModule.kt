package com.mine.minechat.core.tools.di

import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.tool.AgentHookBus
import com.mine.minechat.core.domain.tool.McpToolRegistry
import com.mine.minechat.core.domain.tool.ToolApprovalGate
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.tools.ToolApprovalHook
import com.mine.minechat.core.tools.ToolDispatcherImpl
import com.mine.minechat.core.tools.mcp.McpToolRegistryImpl
import org.koin.dsl.module

// 工具引擎装配：MCP 注册表（连接/发现）+ 分发。
// ToolCatalog 装配在 app（di/AppModules.kt）：knowledge 组实现在 core:knowledge，本模块不认识它。
// per-tool 禁用闸（D7）已于 2026-11-10 退役，dispatcher 不再读禁用集。
val toolModule = module {
    // get() = core:network 注册的共享 OkHttpClient（按类型取，无模块依赖）。
    single<McpToolRegistry> { McpToolRegistryImpl(get(), get()) }
    // 审批闸是默认的 tools/pre-execute 监听器（gate 缺失 = fail-closed 拒绝 ASK 工具）。
    single { AgentHookBus(listOf(ToolApprovalHook(runCatching { get<ToolApprovalGate>() }.getOrNull()))) }
    // 会话激活集：search_tools 命中件记入，下一轮并进 tools 声明。
    single { com.mine.minechat.core.domain.tool.ToolRevealRegistry() }
    single<ToolDispatcher> { ToolDispatcherImpl(get(), get()) }
}