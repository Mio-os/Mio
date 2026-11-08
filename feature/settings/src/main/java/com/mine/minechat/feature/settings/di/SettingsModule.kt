package com.mine.minechat.feature.settings.di

import com.mine.minechat.feature.settings.MaterialEditorViewModel
import com.mine.minechat.feature.settings.SettingsViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val settingsModule = module {
    viewModelOf(::SettingsViewModel)
    viewModelOf(::MaterialEditorViewModel)
}