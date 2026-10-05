package com.mine.minechat.feature.assistant.di

import com.mine.minechat.feature.assistant.AssistantDetailViewModel
import com.mine.minechat.feature.assistant.AssistantEditViewModel
import com.mine.minechat.feature.assistant.AssistantTavernBindingViewModel
import com.mine.minechat.feature.assistant.AssistantViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val assistantModule = module {
    viewModelOf(::AssistantViewModel)
    viewModelOf(::AssistantDetailViewModel)
    viewModelOf(::AssistantEditViewModel)
    viewModelOf(::AssistantTavernBindingViewModel)
}