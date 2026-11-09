package com.mine.minechat.feature.automation.di

import com.mine.minechat.feature.automation.AutomationViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 自动化页 VM 装配（repo + AutomationDispatcher〔编排器〕，两者皆接口，viewModelOf 反射可解）
val automationFeatureModule = module {
    viewModelOf(::AutomationViewModel)
}
