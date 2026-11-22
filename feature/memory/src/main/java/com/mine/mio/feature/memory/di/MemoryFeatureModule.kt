package com.mine.mio.feature.memory.di

import com.mine.mio.feature.memory.MemoryFileEditViewModel
import com.mine.mio.feature.memory.ScopedMemoryViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 记忆 feature 的 Koin 装配
val memoryFeatureModule = module {
    viewModelOf(::ScopedMemoryViewModel)
    viewModelOf(::MemoryFileEditViewModel)
}
