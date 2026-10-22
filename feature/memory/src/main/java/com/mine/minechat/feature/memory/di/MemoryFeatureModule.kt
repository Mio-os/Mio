package com.mine.minechat.feature.memory.di

import com.mine.minechat.feature.memory.MemoryFileEditViewModel
import com.mine.minechat.feature.memory.ScopedMemoryViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 记忆 feature 装配（#55 收口：三 VM 合一 ScopedMemoryViewModel——薄壳 bind 域：全局恒定/助手路由/会话当前）
val memoryFeatureModule = module {
    viewModelOf(::ScopedMemoryViewModel)
    viewModelOf(::MemoryFileEditViewModel)
}
