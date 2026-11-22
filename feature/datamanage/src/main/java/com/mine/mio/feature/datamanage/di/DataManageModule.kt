package com.mine.mio.feature.datamanage.di

import com.mine.mio.feature.datamanage.DataManageViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val dataManageModule = module {
    viewModelOf(::DataManageViewModel)
}