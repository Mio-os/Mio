package com.mine.minechat.feature.datamanage.di

import com.mine.minechat.feature.datamanage.DataManageViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val dataManageModule = module {
    viewModelOf(::DataManageViewModel)
}