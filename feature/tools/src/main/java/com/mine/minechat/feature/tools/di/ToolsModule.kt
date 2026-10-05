package com.mine.minechat.feature.tools.di

import com.mine.minechat.feature.tools.AssistantLocalToolsViewModel
import com.mine.minechat.feature.tools.AssistantMcpToolsViewModel
import com.mine.minechat.feature.tools.HanimeSettingsViewModel
import com.mine.minechat.feature.tools.LocalToolsDetailViewModel
import com.mine.minechat.feature.tools.LocalToolsViewModel
import com.mine.minechat.feature.tools.McpServerDetailViewModel
import com.mine.minechat.feature.tools.McpServersViewModel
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
}