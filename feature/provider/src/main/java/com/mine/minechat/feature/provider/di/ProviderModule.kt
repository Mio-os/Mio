package com.mine.minechat.feature.provider.di

import com.mine.minechat.feature.provider.ModelEditViewModel
import com.mine.minechat.feature.provider.ProviderDetailViewModel
import com.mine.minechat.feature.provider.ProviderViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val providerModule = module {
    viewModelOf(::ProviderViewModel)
    viewModelOf(::ProviderDetailViewModel)
    viewModelOf(::ModelEditViewModel)
}