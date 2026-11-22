package com.mine.mio.feature.assistant.di

import com.mine.mio.core.domain.assistant.AssistantCardImport
import com.mine.mio.feature.assistant.AssistantDetailViewModel
import com.mine.mio.feature.assistant.AssistantEditViewModel
import com.mine.mio.feature.assistant.AssistantTavernBindingViewModel
import com.mine.mio.feature.assistant.AssistantViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val assistantModule = module {
    // 助手生命周期级联用例（core:domain；VM 只做委托）
    single { AssistantCardImport(get(), get(), get()) }
    viewModelOf(::AssistantViewModel)
    viewModelOf(::AssistantDetailViewModel)
    viewModelOf(::AssistantEditViewModel)
    viewModelOf(::AssistantTavernBindingViewModel)
}