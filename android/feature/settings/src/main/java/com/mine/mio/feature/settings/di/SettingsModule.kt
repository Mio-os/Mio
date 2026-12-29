package com.mine.mio.feature.settings.di

import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.feature.settings.NodeSecurityViewModel
import com.mine.mio.feature.settings.PermissionsViewModel
import com.mine.mio.feature.settings.ServerNodesViewModel
import com.mine.mio.feature.settings.SettingsThemeCreateViewModel
import com.mine.mio.feature.settings.SettingsThemeEditViewModel
import com.mine.mio.feature.settings.SettingsViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val settingsModule = module {
    viewModel { SettingsViewModel(get(), getOrNull(), get(), get()) }
    viewModel { PermissionsViewModel(get(), get(), getOrNull()) }
    viewModelOf(::ServerNodesViewModel)
    viewModel { NodeSecurityViewModel(get(), get()) }
    viewModel { (colorMode: ThemeColorMode) -> SettingsThemeCreateViewModel(get(), colorMode, get()) }
    viewModel { (themeId: String) -> SettingsThemeEditViewModel(get(), themeId, get()) }
}