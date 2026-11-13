package com.mine.minechat.feature.assistant.di

import com.mine.minechat.core.domain.assistant.AssistantCardImport
import com.mine.minechat.core.domain.assistant.AssistantDeletion
import com.mine.minechat.feature.assistant.AssistantDetailViewModel
import com.mine.minechat.feature.assistant.AssistantEditViewModel
import com.mine.minechat.feature.assistant.AssistantTavernBindingViewModel
import com.mine.minechat.feature.assistant.AssistantViewModel
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val assistantModule = module {
    // 助手生命周期级联用例（core:domain；VM 只做委托）
    single { AssistantCardImport(get(), get(), get()) }
    // 删除级联依赖：仓库 + 记忆 + 会话 + 日程 + 待办 + 选中态 + G2 内核钩子（cancel+join → forget，
    // 顺序镜像 SessionDeletion；join 帽 5s 同款口径——工具不理取消时也不让删除卡死）
    single {
        AssistantDeletion(
            assistantRepo = get(),
            memoryRepo = get(),
            sessionRepo = get(),
            automation = get(),
            todos = get(),
            selection = get(),
            onBeforeCascade = { ids ->
                val kernel = get<com.mine.minechat.core.kernel.AgentKernel>()
                ids.forEach { sid ->
                    kernel.cancelSession(sid)?.let { rid ->
                        withTimeoutOrNull(5_000L) { kernel.await(rid) }
                    }
                }
            },
            onAfterCascade = { ids ->
                val kernel = get<com.mine.minechat.core.kernel.AgentKernel>()
                ids.forEach { kernel.forget(it) }
            },
        )
    }
    viewModelOf(::AssistantViewModel)
    viewModelOf(::AssistantDetailViewModel)
    viewModelOf(::AssistantEditViewModel)
    viewModelOf(::AssistantTavernBindingViewModel)
}