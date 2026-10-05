package com.mine.minechat.core.tools.di

import com.mine.minechat.core.domain.repository.McpServerRepository
import com.mine.minechat.core.domain.tool.McpToolRegistry
import com.mine.minechat.core.domain.tool.ToolDispatcher
import com.mine.minechat.core.tools.ToolDispatcherImpl
import com.mine.minechat.core.tools.mcp.McpToolRegistryImpl
import org.koin.dsl.module

// 工具引擎装配：MCP 注册表（连接/发现）+ 分发。
// ToolCatalog 装配已上移 app（di/AppModules.kt）：本地工具清单 = moegirlTools() + knowledgeTools(…)，
// knowledge 组实现在 core:knowledge，core:tools 不认识它（§2.1 app = DI 装配层，方案 v3.1 §5）。
val toolModule = module {
    // get() = 共享 OkHttpClient（由 core:network 的 NetworkModule 注册；此处只按类型取，无模块依赖）——
    // MCP 与本地爬虫工具由此共用那一个连接池（性能债务 #5）。
    single<McpToolRegistry> { McpToolRegistryImpl(get(), get()) }
    single<ToolDispatcher> { ToolDispatcherImpl(get()) }
}