package com.mine.minechat.feature.memory.di

import com.mine.minechat.feature.memory.MemoryReviewViewModel
import com.mine.minechat.feature.memory.MemoryFileEditViewModel
import com.mine.minechat.feature.memory.ScopedMemoryViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 记忆 feature 的 Koin 装配
val memoryFeatureModule = module {
    viewModelOf(::MemoryReviewViewModel)
    viewModelOf(::ScopedMemoryViewModel)
    viewModelOf(::MemoryFileEditViewModel)
}
