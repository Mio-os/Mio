package com.mine.mio.feature.preset.di

import com.mine.mio.feature.preset.PresetDetailViewModel
import com.mine.mio.feature.preset.PresetEntryViewModel
import com.mine.mio.feature.preset.PresetViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val presetModule = module {
    viewModelOf(::PresetViewModel)
    viewModelOf(::PresetDetailViewModel)
    viewModelOf(::PresetEntryViewModel)
}
