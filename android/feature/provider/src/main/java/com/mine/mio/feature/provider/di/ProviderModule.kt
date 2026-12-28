package com.mine.mio.feature.provider.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.provider.ModelEditViewModel
import com.mine.mio.feature.provider.ProviderDetailViewModel
import com.mine.mio.feature.provider.ProviderViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val providerModule = module {
    viewModel { ProviderViewModel(get<MioApi>().chat.providers) }
    viewModel {
        val api = get<MioApi>()
        ProviderDetailViewModel(
            providerRepo = api.chat.providers,
            modelRepo = api.chat.models,
            remoteModelRepo = api.system.remoteModels,
            chatStreamRepo = api.system.chatStream,
        )
    }
    viewModel {
        val api = get<MioApi>()
        ModelEditViewModel(
            modelRepo = api.chat.models,
            providerRepo = api.chat.providers,
            media = api.media.library,
        )
    }
}
