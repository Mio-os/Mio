package com.mine.mio.feature.datadetails.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.datadetails.AssistantUsageViewModel
import com.mine.mio.feature.datadetails.DataDetailsViewModel
import com.mine.mio.feature.datadetails.ImageGalleryViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val dataDetailsModule = module {
    viewModel {
        val api = get<MioApi>()
        DataDetailsViewModel(
            storageRepo = api.system.storageStats,
            cleanerRepo = api.system.storageCleaner,
        )
    }
    viewModel { AssistantUsageViewModel(storageRepo = get<MioApi>().system.storageStats) }
    viewModel { ImageGalleryViewModel(repository = get<MioApi>().media.library) }
}
