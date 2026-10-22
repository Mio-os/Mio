package com.mine.minechat.feature.tools.di

import com.mine.minechat.feature.tools.AssistantLocalToolsViewModel
import com.mine.minechat.feature.tools.AssistantMcpToolsViewModel
import com.mine.minechat.feature.tools.HanimeSettingsViewModel
import com.mine.minechat.feature.tools.LocalToolsDetailViewModel
import com.mine.minechat.feature.tools.LocalToolsViewModel
import com.mine.minechat.feature.tools.McpServerDetailViewModel
import com.mine.minechat.feature.tools.McpServersViewModel
import com.mine.minechat.feature.tools.SessionLocalToolsViewModel
import com.mine.minechat.feature.tools.SessionMcpToolsViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val toolsModule = module {
    viewModelOf(::LocalToolsViewModel)
    viewModelOf(::LocalToolsDetailViewModel)
    viewModelOf(::HanimeSettingsViewModel)
    viewModelOf(::McpServersViewModel)
    viewModelOf(::McpServerDetailViewModel)
    viewModelOf(::AssistantLocalToolsViewModel)
    viewModelOf(::AssistantMcpToolsViewModel)
    // 会话版工具两页（#54）：读写当前会话 config 快照，入口 = 聊天配置面板「工具」两胶囊
    viewModelOf(::SessionLocalToolsViewModel)
    viewModelOf(::SessionMcpToolsViewModel)
}