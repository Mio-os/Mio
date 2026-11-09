package com.mine.minechat.feature.tools.di

import com.mine.minechat.feature.tools.AssistantLocalToolsViewModel
import com.mine.minechat.feature.tools.HanimeSettingsViewModel
import com.mine.minechat.feature.tools.LocalToolsDetailViewModel
import com.mine.minechat.feature.tools.LocalToolsViewModel
import com.mine.minechat.feature.tools.McpServerDetailViewModel
import com.mine.minechat.feature.tools.McpServersViewModel
import com.mine.minechat.feature.tools.PluginDetailViewModel
import com.mine.minechat.feature.tools.PluginViewModel
import com.mine.minechat.feature.tools.SessionLocalToolsViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 助手/会话·本地工具 VM：勾 = 进上下文，不勾 = 沉池子靠搜索揭示；MCP 准入 = server.enabled 全局开关。
val toolsModule = module {
    viewModelOf(::LocalToolsViewModel)
    viewModelOf(::LocalToolsDetailViewModel)
    viewModelOf(::HanimeSettingsViewModel)
    viewModelOf(::McpServersViewModel)
    viewModelOf(::McpServerDetailViewModel)
    viewModelOf(::AssistantLocalToolsViewModel)
    viewModelOf(::SessionLocalToolsViewModel)
    // ⚠ 带 CoroutineDispatcher 默认参的 VM 不走 viewModelOf 反射（Koin 看不见默认值，会把 io 参数当依赖去图里解析 → No definition 崩溃；
    // KoinReflectionInjectionGateTest 门禁会拦截此形态）
    viewModel { PluginViewModel(get(), get()) }
    viewModel { PluginDetailViewModel(get(), get()) }
}
