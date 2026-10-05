package com.mine.minechat.feature.datadetails.di

import com.mine.minechat.feature.datadetails.AssistantUsageViewModel
import com.mine.minechat.feature.datadetails.DataDetailsViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val dataDetailsModule = module {
    viewModelOf(::DataDetailsViewModel)
    viewModelOf(::AssistantUsageViewModel)
}