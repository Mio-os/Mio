package com.mine.mio.feature.provider.di

import com.mine.mio.feature.provider.ModelEditViewModel
import com.mine.mio.feature.provider.ProviderDetailViewModel
import com.mine.mio.feature.provider.ProviderViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val providerModule = module {
    viewModelOf(::ProviderViewModel)
    viewModelOf(::ProviderDetailViewModel)
    viewModelOf(::ModelEditViewModel)
}