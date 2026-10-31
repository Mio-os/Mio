package com.mine.minechat.feature.netcapture.di

import com.mine.minechat.feature.netcapture.NetworkCaptureViewModel
import com.mine.minechat.feature.netcapture.NetworkLogDetailViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val netcaptureModule = module {
    viewModelOf(::NetworkCaptureViewModel)
    // 请求详情子页（原弹层形态已删除）：按 id 订阅列表，条目被挤掉即空态
    viewModelOf(::NetworkLogDetailViewModel)
}