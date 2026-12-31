package com.mine.mio.feature.home.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.home.HomeViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val homeModule = module {
    viewModel {
        HomeViewModel(
            usageStatsRepository = get<MioApi>().system.usageStats,
            clientActivityRepository = get(),
            serverNodesController = get(),
        )
    }
}
