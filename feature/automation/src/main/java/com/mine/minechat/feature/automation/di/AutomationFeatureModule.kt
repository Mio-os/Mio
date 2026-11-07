package com.mine.minechat.feature.automation.di

import com.mine.minechat.feature.automation.AutomationViewModel
import org.koin.androidx.viewmodel.dsl.viewModelOf
import org.koin.dsl.module

val automationFeatureModule = module {
    viewModelOf(::AutomationViewModel)
}
