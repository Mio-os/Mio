package com.mine.minechat.feature.settings.di

import com.mine.minechat.core.model.ThemeColorMode
import com.mine.minechat.feature.settings.SettingsThemeCreateViewModel
import com.mine.minechat.feature.settings.SettingsThemeEditViewModel
import com.mine.minechat.feature.settings.A2uiSpikeViewModel
import com.mine.minechat.feature.settings.SettingsViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val settingsModule = module {
    viewModelOf(::SettingsViewModel)
    viewModel { (colorMode: ThemeColorMode) -> SettingsThemeCreateViewModel(get(), colorMode) }
    viewModel { (themeId: String) -> SettingsThemeEditViewModel(get(), themeId) }
    viewModelOf(::A2uiSpikeViewModel)
}