package com.mine.minechat.core.mobile.di

import com.mine.minechat.core.domain.repository.MobileStatusRepository
import com.mine.minechat.core.mobile.MobileAdb
import com.mine.minechat.core.mobile.MobileBridge
import com.mine.minechat.core.mobile.MobileCapture
import com.mine.minechat.core.mobile.MobileStatusRepositoryImpl
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// core:mobile 装配：桥（无障碍通道）+ 视觉通道单例（MobileCaptureService 注入）+
// ADB 通道单例（Shizuku）+ 状态口绑定。mobile_* 工具经 mobileTools(…) 汇入 app 的 ToolCatalog。
val mobileModule = module {
    single { MobileBridge(androidContext()) }
    single { MobileCapture() }
    single { MobileAdb(androidContext()) }
    single<MobileStatusRepository> { MobileStatusRepositoryImpl(get(), get(), get()) }
}
