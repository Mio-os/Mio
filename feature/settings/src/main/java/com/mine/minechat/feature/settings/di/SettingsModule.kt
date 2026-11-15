package com.mine.minechat.feature.settings.di

import com.mine.minechat.feature.settings.KnowledgeMemoryViewModel
import org.koin.core.module.dsl.viewModel
import com.mine.minechat.feature.settings.SettingsViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val settingsModule = module {
    viewModelOf(::SettingsViewModel)
    viewModel { (initialTab: Int) -> KnowledgeMemoryViewModel(initialTab, get()) }
}