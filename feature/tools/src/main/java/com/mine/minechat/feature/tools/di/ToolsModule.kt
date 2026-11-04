package com.mine.minechat.feature.tools.di

import com.mine.minechat.feature.tools.AssistantLocalToolsViewModel
import com.mine.minechat.feature.tools.HanimeSettingsViewModel
import com.mine.minechat.feature.tools.LocalToolsDetailViewModel
import com.mine.minechat.feature.tools.LocalToolsViewModel
import com.mine.minechat.feature.tools.McpServerDetailViewModel
import com.mine.minechat.feature.tools.McpServersViewModel
import com.mine.minechat.feature.tools.SessionLocalToolsViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// #67：助手·MCP / 会话·MCP 两 VM 退役（助手/会话不承载 MCP 配置——准入 = server.enabled 全局开关）；
// 助手·本地工具 / 会话·本地工具 VM 保留（勾选语义 = 常驻：勾 = 进上下文，不勾 = 沉池子靠搜索揭示）。
val toolsModule = module {
    viewModelOf(::LocalToolsViewModel)
    viewModelOf(::LocalToolsDetailViewModel)
    viewModelOf(::HanimeSettingsViewModel)
    viewModelOf(::McpServersViewModel)
    viewModelOf(::McpServerDetailViewModel)
    viewModelOf(::AssistantLocalToolsViewModel)
    viewModelOf(::SessionLocalToolsViewModel)
}
