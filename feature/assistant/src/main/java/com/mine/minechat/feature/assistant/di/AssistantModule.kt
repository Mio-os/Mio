package com.mine.minechat.feature.assistant.di

import com.mine.minechat.core.domain.assistant.AssistantCardImport
import com.mine.minechat.core.domain.assistant.AssistantDeletion
import com.mine.minechat.feature.assistant.AssistantDetailViewModel
import com.mine.minechat.feature.assistant.AssistantEditViewModel
import com.mine.minechat.feature.assistant.AssistantTavernBindingViewModel
import com.mine.minechat.feature.assistant.AssistantViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val assistantModule = module {
    // 助手生命周期级联用例（core:domain；VM 只做委托）
    single { AssistantCardImport(get(), get(), get()) }
    // 删除级联依赖：仓库 + 记忆 + 会话 + 日程 + 待办 + 选中态
    single { AssistantDeletion(get(), get(), get(), get(), get(), get()) }
    viewModelOf(::AssistantViewModel)
    viewModelOf(::AssistantDetailViewModel)
    viewModelOf(::AssistantEditViewModel)
    viewModelOf(::AssistantTavernBindingViewModel)
}