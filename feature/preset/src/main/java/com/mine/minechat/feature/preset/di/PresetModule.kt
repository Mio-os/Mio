package com.mine.minechat.feature.preset.di

import com.mine.minechat.feature.preset.PresetDetailViewModel
import com.mine.minechat.feature.preset.PresetEntryViewModel
import com.mine.minechat.feature.preset.PresetViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val presetModule = module {
    viewModelOf(::PresetViewModel)
    viewModelOf(::PresetDetailViewModel)
    viewModelOf(::PresetEntryViewModel)
}
