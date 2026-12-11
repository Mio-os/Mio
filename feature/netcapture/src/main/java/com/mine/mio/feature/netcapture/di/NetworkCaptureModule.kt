package com.mine.mio.feature.netcapture.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.feature.netcapture.NetworkCaptureViewModel
import com.mine.mio.feature.netcapture.NetworkLogDetailViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val netcaptureModule = module {
    viewModel { NetworkCaptureViewModel(networkLogRepo = get<MioApi>().system.networkLogs) }
    // 请求详情子页：按 id 订阅列表，条目被挤掉即空态
    viewModel { NetworkLogDetailViewModel(networkLogRepo = get<MioApi>().system.networkLogs) }
}