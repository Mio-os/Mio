package com.mine.minechat.feature.netcapture.di

import com.mine.minechat.feature.netcapture.NetworkCaptureViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val netcaptureModule = module {
    viewModelOf(::NetworkCaptureViewModel)
}
