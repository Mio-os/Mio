package com.mine.mio.feature.preset.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.preset.PresetDetailViewModel
import com.mine.mio.feature.preset.PresetEntryViewModel
import com.mine.mio.feature.preset.PresetViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val presetModule = module {
    viewModel { PresetViewModel(get<MioApi>().assets.presets) }
    viewModel { PresetDetailViewModel(get<MioApi>().assets.presets) }
    viewModel { PresetEntryViewModel(get<MioApi>().assets.presets) }
}
