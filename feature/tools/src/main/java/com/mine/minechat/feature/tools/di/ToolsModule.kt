package com.mine.minechat.feature.tools.di

import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.feature.tools.AssistantLocalToolsViewModel
import com.mine.minechat.feature.tools.HanimeSettingsViewModel
import com.mine.minechat.feature.tools.WebSearchSettingsViewModel
import com.mine.minechat.feature.tools.WebSearchListViewModel
import com.mine.minechat.feature.tools.LocalToolsDetailViewModel
import com.mine.minechat.feature.tools.LocalToolsViewModel
import com.mine.minechat.feature.tools.MobileSettingsViewModel
import com.mine.minechat.feature.tools.McpServerDetailViewModel
import com.mine.minechat.feature.tools.McpServersViewModel
import com.mine.minechat.feature.tools.PluginDetailViewModel
import com.mine.minechat.feature.tools.PluginViewModel
import com.mine.minechat.feature.tools.SessionLocalToolsViewModel
import com.mine.minechat.feature.tools.VercelSettingsViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 助手/会话·本地工具 VM：勾 = 进上下文，不勾 = 沉池子靠搜索揭示；MCP 准入 = server.enabled 全局开关。
val toolsModule = module {
    viewModelOf(::LocalToolsViewModel)
    viewModelOf(::LocalToolsDetailViewModel)
    viewModelOf(::HanimeSettingsViewModel)
    viewModelOf(::VercelSettingsViewModel)
    viewModelOf(::WebSearchSettingsViewModel)
    viewModelOf(::WebSearchListViewModel)
    viewModelOf(::MobileSettingsViewModel)
    viewModelOf(::McpServersViewModel)
    viewModelOf(::McpServerDetailViewModel)
    viewModelOf(::AssistantLocalToolsViewModel)
    viewModel { (owner: SessionConfigOwner) ->
        SessionLocalToolsViewModel(owner, get(), get(), get(), get(), get(), get(), get(), get(), get(), get())
    }
    // ⚠ 带 CoroutineDispatcher 默认参的 VM 不走 viewModelOf 反射（Koin 看不见默认值，会把 io 参数当依赖去图里解析 → No definition 崩溃；
    // 手写 viewModel { } 时同样只显式传注册过的参数——io 调度器一律吃构造默认值（2026-11-10 插件详情页崩溃实证：
    // PluginDetailViewModel 多传一个 get() 去解析 CoroutineDispatcher，全图无此定义，进页即崩）；
    // KoinReflectionInjectionGateTest 门禁会拦截此形态）
    viewModel { PluginViewModel(get(), get()) }
    viewModel { PluginDetailViewModel(get(), get()) }
}
