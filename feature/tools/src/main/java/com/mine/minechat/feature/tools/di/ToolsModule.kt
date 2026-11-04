package com.mine.minechat.feature.tools.di

import com.mine.minechat.feature.tools.AssistantToolBindingsViewModel
import com.mine.minechat.feature.tools.HanimeSettingsViewModel
import com.mine.minechat.feature.tools.LocalToolsDetailViewModel
import com.mine.minechat.feature.tools.LocalToolsViewModel
import com.mine.minechat.feature.tools.McpServerDetailViewModel
import com.mine.minechat.feature.tools.McpServersViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// #67 工具按需暴露：助手/会话工具开关四 VM 已退役（工具配置全局化，管理面 = 工具集合页）；
// 绑定三件（知识库/工作环境/生图模型 = 助手级运行资源）收编进 AssistantToolBindingsViewModel。
val toolsModule = module {
    viewModelOf(::LocalToolsViewModel)
    viewModelOf(::LocalToolsDetailViewModel)
    viewModelOf(::HanimeSettingsViewModel)
    viewModelOf(::McpServersViewModel)
    viewModelOf(::McpServerDetailViewModel)
    viewModelOf(::AssistantToolBindingsViewModel)
}
