package com.mine.mio.feature.assistant.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.assistant.AssistantCardImport
import com.mine.mio.feature.assistant.AssistantDetailViewModel
import com.mine.mio.feature.assistant.AssistantEditViewModel
import com.mine.mio.feature.assistant.AssistantViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val assistantModule = module {
    single {
        val api = get<MioApi>()
        AssistantCardImport(api.chat.assistants, api.assets.regexes)
    }
    viewModel {
        val api = get<MioApi>()
        AssistantViewModel(api.chat.assistants, api.assets.regexes, get(), get())
    }
    viewModel { AssistantDetailViewModel(get<MioApi>().chat.assistants) }
    viewModel {
        AssistantEditViewModel(
            assistantRepo = get<MioApi>().chat.assistants,
            serverNodes = getOrNull(),
        )
    }
}
