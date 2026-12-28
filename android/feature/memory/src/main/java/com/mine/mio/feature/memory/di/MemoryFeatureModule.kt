package com.mine.mio.feature.memory.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.memory.MemoryFileEditViewModel
import com.mine.mio.feature.memory.ScopedMemoryViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

// 记忆 feature 装配：经由唯一总出口 MioApi 取用两层记忆与上下文配置
val memoryFeatureModule = module {
    viewModel {
        val api = get<MioApi>()
        ScopedMemoryViewModel(
            memoryRepo = api.assets.memory,
            configRepo = api.chat.config,
            sessionRepo = api.chat.sessions,
            modelRepo = api.chat.models,
            presetRepo = api.assets.presets,
        )
    }
    viewModel { MemoryFileEditViewModel(get<MioApi>().assets.memory) }
}
