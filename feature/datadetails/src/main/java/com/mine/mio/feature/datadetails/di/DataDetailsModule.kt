package com.mine.mio.feature.datadetails.di

import com.mine.mio.feature.datadetails.AssistantUsageViewModel
import com.mine.mio.feature.datadetails.DataDetailsViewModel
import com.mine.mio.feature.datadetails.ImageGalleryViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val dataDetailsModule = module {
    viewModelOf(::DataDetailsViewModel)
    viewModelOf(::AssistantUsageViewModel)
    viewModelOf(::ImageGalleryViewModel)
}
