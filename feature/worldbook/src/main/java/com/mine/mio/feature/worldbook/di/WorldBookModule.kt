package com.mine.mio.feature.worldbook.di

import com.mine.mio.feature.worldbook.WorldBookDetailViewModel
import com.mine.mio.feature.worldbook.WorldBookEntryViewModel
import com.mine.mio.feature.worldbook.WorldBookViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val worldBookModule = module {
    viewModelOf(::WorldBookViewModel)
    viewModelOf(::WorldBookDetailViewModel)
    viewModelOf(::WorldBookEntryViewModel)
}
