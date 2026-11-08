package com.mine.minechat.feature.tools.di

import com.mine.minechat.feature.tools.AssistantLocalToolsViewModel
import com.mine.minechat.feature.tools.HanimeSettingsViewModel
import com.mine.minechat.feature.tools.LocalToolsDetailViewModel
import com.mine.minechat.feature.tools.LocalToolsViewModel
import com.mine.minechat.feature.tools.McpServerDetailViewModel
import com.mine.minechat.feature.tools.McpServersViewModel
import com.mine.minechat.feature.tools.PluginPageViewModel
import com.mine.minechat.feature.tools.PluginViewModel
import com.mine.minechat.feature.tools.SessionLocalToolsViewModel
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
    viewModelOf(::PluginViewModel)
    viewModelOf(::PluginPageViewModel)
}
