package com.mine.minechat.feature.memory.di

import com.mine.minechat.feature.memory.AssistantMemoryViewModel
import com.mine.minechat.feature.memory.MemoryFileEditViewModel
import com.mine.minechat.feature.memory.MemoryViewModel
import com.mine.minechat.feature.memory.SessionMemoryViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 记忆 feature 装配：总览页 + 助手记忆页 + 会话记忆页（#55）+ 编辑页 ViewModel（app 壳 includes 汇聚；仓库/调度器接口由 core 侧模块提供）
val memoryFeatureModule = module {
    viewModelOf(::MemoryViewModel)
    viewModelOf(::AssistantMemoryViewModel)
    viewModelOf(::SessionMemoryViewModel)
    viewModelOf(::MemoryFileEditViewModel)
}
