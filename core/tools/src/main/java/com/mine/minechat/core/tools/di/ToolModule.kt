package com.mine.minechat.core.tools.di

import android.content.Context
import com.mine.minechat.core.domain.tool.AgentHookBus
import com.mine.minechat.core.domain.tool.McpOAuthCoordinator
import com.mine.minechat.core.domain.tool.McpToolRegistry
import com.mine.minechat.core.domain.tool.SessionPermissions
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.tools.SessionPermissionController
import com.mine.minechat.core.tools.ToolDispatcherImpl
import com.mine.minechat.core.tools.mcp.McpOAuthCoordinatorImpl
import com.mine.minechat.core.tools.mcp.McpToolRegistryImpl
import org.koin.dsl.module
import java.io.File

// 工具引擎装配：MCP OAuth 协调器 + MCP 注册表（连接/发现）+ 分发。
// ToolCatalog 装配在 app（di/AppModules.kt）：knowledge 组实现在 core:knowledge，本模块不认识它。
// per-tool 禁用闸（D7）已于 2026-11-10 退役，dispatcher 不再读禁用集。
val toolModule = module {
    // get() = core:network 注册的共享 OkHttpClient（按类型取，无模块依赖）。
    single<McpOAuthCoordinator> { McpOAuthCoordinatorImpl(get(), get()) }
    single<McpToolRegistry> {
        McpToolRegistryImpl(
            base = get(),
            settings = get(),
            oauth = get(),
            imageOutDir = File(get<Context>().cacheDir, "mcp-images"),
        )
    }
    // SessionPermissionController owns tool admission and approval.
    single { AgentHookBus.EMPTY }
    single { SessionPermissionController(get(), get(), get(), questions = get()) }
    single<com.mine.minechat.core.domain.tool.ToolOfferPolicy> { get<SessionPermissionController>() }
    single<SessionPermissions> { get<SessionPermissionController>() }
    // 会话激活集：search_tools 命中件记入，下一轮并进 tools 声明。
    single { com.mine.minechat.core.domain.tool.ToolRevealRegistry() }
    single<ToolDispatcher> { ToolDispatcherImpl(get(), get(), get()) }
}
