package com.mine.minechat.feature.worldbook.di

import com.mine.minechat.feature.worldbook.WorldBookDetailViewModel
import com.mine.minechat.feature.worldbook.WorldBookEntryViewModel
import com.mine.minechat.feature.worldbook.WorldBookViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val worldBookModule = module {
    viewModelOf(::WorldBookViewModel)
    viewModelOf(::WorldBookDetailViewModel)
    viewModelOf(::WorldBookEntryViewModel)
}
