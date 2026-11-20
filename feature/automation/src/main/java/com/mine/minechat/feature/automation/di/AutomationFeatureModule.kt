package com.mine.minechat.feature.automation.di

import com.mine.minechat.feature.automation.AutomationBindingsViewModel
import com.mine.minechat.feature.automation.AutomationEditorViewModel
import com.mine.minechat.feature.automation.AutomationScopePickerViewModel
import com.mine.minechat.feature.automation.AutomationTaskViewModel
import com.mine.minechat.feature.automation.AutomationViewModel
import com.mine.minechat.feature.automation.MemoryAutomationRunsViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// 自动化三页 VM 装配（列表 / 详情 / 编辑器；repo + AutomationDispatcher〔编排器〕皆接口，viewModelOf 反射可解）
val automationFeatureModule = module {
    viewModelOf(::AutomationViewModel)
    viewModelOf(::MemoryAutomationRunsViewModel)
    viewModelOf(::AutomationTaskViewModel)
    viewModelOf(::AutomationEditorViewModel)
    viewModelOf(::AutomationBindingsViewModel)
    viewModelOf(::AutomationScopePickerViewModel)
}
