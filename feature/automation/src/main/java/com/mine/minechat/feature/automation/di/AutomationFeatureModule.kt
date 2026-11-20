package com.mine.minechat.feature.automation.di

import com.mine.minechat.feature.automation.AutomationBindingsViewModel
import com.mine.minechat.feature.automation.AutomationEditorViewModel
import com.mine.minechat.feature.automation.AutomationScopePickerViewModel
import com.mine.minechat.feature.automation.AutomationTaskViewModel
import com.mine.minechat.feature.automation.AutomationViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val automationFeatureModule = module {
    viewModelOf(::AutomationViewModel)
    viewModelOf(::AutomationTaskViewModel)
    viewModelOf(::AutomationEditorViewModel)
    viewModelOf(::AutomationBindingsViewModel)
    viewModelOf(::AutomationScopePickerViewModel)
}
