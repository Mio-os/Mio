package com.mine.mio.feature.tools.di

import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.feature.tools.AssistantLocalToolsViewModel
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
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 助手/会话·本地工具 VM：勾 = 进上下文，不勾 = 沉池子靠搜索揭示；MCP 准入 = server.enabled 全局开关。
val toolsModule = module {
    viewModel { LocalToolsViewModel(get(), getOrNull()) }
    viewModelOf(::LocalToolsDetailViewModel)
    viewModelOf(::HanimeSettingsViewModel)
    viewModelOf(::VercelSettingsViewModel)
    viewModelOf(::WebSearchSettingsViewModel)
    viewModelOf(::WebSearchListViewModel)
    viewModel { MobileSettingsViewModel(get(), getOrNull()) }
    viewModelOf(::McpServersViewModel)
    viewModelOf(::McpServerDetailViewModel)
    viewModelOf(::AssistantLocalToolsViewModel)
    viewModel { (owner: SessionConfigOwner) ->
        SessionLocalToolsViewModel(owner, get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), getOrNull())
    }
    // ⚠ 带 CoroutineDispatcher 默认参的 VM 不走 viewModelOf 反射（Koin 看不见默认值，会把 io 参数当依赖去图里解析 → No definition 崩溃；
    // 手写 viewModel { } 时同样只显式传注册过的参数——io 调度器一律吃构造默认值（2026-11-10 插件详情页崩溃实证：
    // PluginDetailViewModel 多传一个 get() 去解析 CoroutineDispatcher，全图无此定义，进页即崩）；
    // KoinReflectionInjectionGateTest 门禁会拦截此形态）
    viewModel { PluginViewModel(get(), get()) }
    viewModel {
        PluginDetailViewModel(
            pluginManager = get(),
            descriptionRepo = get(),
            assistantRepo = get(),
            sessionRepo = get(),
            runtimeStatusProvider = get(),
            keepAliveControl = get(),
            serverNodes = getOrNull(),
        )
    }
}
