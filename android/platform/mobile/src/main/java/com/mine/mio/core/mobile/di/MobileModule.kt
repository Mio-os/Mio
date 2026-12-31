package com.mine.mio.core.mobile.di

import com.mine.mio.core.domain.repository.MobileStatusRepository
import com.mine.mio.core.domain.privilege.AdbShellExecutor
import com.mine.mio.core.mobile.MobileAdb
import com.mine.mio.core.mobile.MobileBridge
import com.mine.mio.core.mobile.MobileCapture
import com.mine.mio.core.mobile.MobileStatusRepositoryImpl
import com.mine.mio.core.mobile.VirtualDisplayController
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// core:mobile 装配：桥（无障碍通道）+ 视觉通道单例（MobileCaptureService 注入）+
// ADB 通道单例（Shizuku）+ 后台虚拟副屏控制器 + 状态口绑定。mobile_* 工具经 mobileTools(…) 汇入 app 的 ToolCatalog。
val mobileModule = module {
    single { MobileBridge(androidContext()) }
    single { MobileCapture() }
    single { MobileAdb(androidContext()) }
    single { VirtualDisplayController(androidContext(), getOrNull()) }
    single<AdbShellExecutor> { get<MobileAdb>() }
    single<MobileStatusRepository> { MobileStatusRepositoryImpl(get(), get(), get()) }
}
