package com.mine.mio.feature.tools.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.feature.tools.HanimeSettingsViewModel
import com.mine.mio.feature.tools.WebSearchSettingsViewModel
import com.mine.mio.feature.tools.WebSearchListViewModel
import com.mine.mio.feature.tools.LocalToolsDetailViewModel
import com.mine.mio.feature.tools.LocalToolsViewModel
import com.mine.mio.feature.tools.MobileSettingsViewModel
import com.mine.mio.feature.tools.McpServerDetailViewModel
import com.mine.mio.feature.tools.McpServersViewModel
import com.mine.mio.feature.tools.PluginDetailViewModel
import com.mine.mio.feature.tools.PluginViewModel
import com.mine.mio.feature.tools.SessionLocalToolsViewModel
import com.mine.mio.feature.tools.VercelSettingsViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

// 助手/会话·本地工具 VM：勾 = 进上下文，不勾 = 沉池子靠搜索揭示；MCP 准入 = server.enabled 全局开关。
val toolsModule = module {
    viewModel {
        LocalToolsViewModel(
            catalog = get<MioApi>().tools.toolCatalog,
            serverNodes = getOrNull(),
        )
    }
    viewModel {
        val api = get<MioApi>()
        LocalToolsDetailViewModel(
            catalog = api.tools.toolCatalog,
            descriptionRepo = api.tools.toolDescriptions,
            serverNodes = getOrNull(),
        )
    }
    viewModel {
        HanimeSettingsViewModel(
            settingsRepo = get<MioApi>().tools.toolSettings,
            serverNodes = getOrNull(),
        )
    }
    viewModel {
        val api = get<MioApi>()
        VercelSettingsViewModel(
            settings = api.tools.toolSettings,
            gateway = api.tools.vercelGateway,
        )
    }
    viewModel {
        val api = get<MioApi>()
        WebSearchSettingsViewModel(
            repository = api.tools.webSearchSettings,
            search = api.tools.webSearch,
            catalog = api.tools.toolCatalog,
            serverNodes = getOrNull(),
        )
    }
    viewModel { WebSearchListViewModel(repository = get<MioApi>().tools.webSearchSettings) }
    viewModel { MobileSettingsViewModel(get(), getOrNull()) }
    viewModel {
        val api = get<MioApi>()
        McpServersViewModel(
            mcpServerRepo = api.tools.mcpServers,
            registry = api.tools.mcpToolRegistry,
            oauth = api.tools.mcpOAuth,
        )
    }
    viewModel {
        val api = get<MioApi>()
        McpServerDetailViewModel(
            mcpServerRepo = api.tools.mcpServers,
            registry = api.tools.mcpToolRegistry,
            descriptionRepo = api.tools.toolDescriptions,
            toolSettingsRepo = api.tools.toolSettings,
            oauth = api.tools.mcpOAuth,
            serverNodes = getOrNull(),
        )
    }
    viewModel { (owner: SessionConfigOwner) ->
        val api = get<MioApi>()
        SessionLocalToolsViewModel(
            owner = owner,
            selection = get(),
            configs = get(),
            knowledgeBaseRepo = api.assets.knowledgeBases,
            workEnvRepo = api.assets.workEnvs,
            modelRepo = api.chat.models,
            permissionEnvironments = api.tools.permissionEnvironments,
            workspaceRebinder = getOrNull(),
            presets = api.assets.presets,
            workspaceSourcesInspector = api.tools.workspaceSources,
            workspaceRepo = api.assets.workspaces,
        )
    }
    // ⚠ 带 CoroutineDispatcher 默认参的 VM 不走 viewModelOf 反射（Koin 看不见默认值，会把 io 参数当依赖去图里解析 → No definition 崩溃；
    // 手写 viewModel { } 时同样只显式传注册过的参数——io 调度器一律吃构造默认值（2026-11-10 插件详情页崩溃实证：
    // PluginDetailViewModel 多传一个 get() 去解析 CoroutineDispatcher，全图无此定义，进页即崩）；
    // KoinReflectionInjectionGateTest 门禁会拦截此形态）
    viewModel {
        PluginViewModel(
            pluginManager = get(),
            catalog = get<MioApi>().tools.toolCatalog,
        )
    }
    viewModel {
        val api = get<MioApi>()
        PluginDetailViewModel(
            pluginManager = get(),
            descriptionRepo = api.tools.toolDescriptions,
            assistantRepo = api.chat.assistants,
            sessionRepo = api.chat.sessions,
            runtimeStatusProvider = api.tools.pluginRuntimeStatus,
            keepAliveControl = get(),
            serverNodes = getOrNull(),
        )
    }
}
