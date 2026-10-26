package com.mine.minechat.feature.globalconfig.di

import com.mine.minechat.feature.globalconfig.GlobalConfigViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val globalConfigModule = module {
    viewModelOf(::GlobalConfigViewModel)
}
