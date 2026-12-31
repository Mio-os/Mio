package com.mine.mio.core.container.android

import com.mine.mio.core.domain.privilege.AdbShellExecutor
import com.mine.mio.core.domain.privilege.AndroidPrivilegeRepository
import com.mine.mio.core.domain.privilege.PrivilegedShellExecutor
import com.mine.mio.core.container.env.HostPrivilegeGateway
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// Android 侧 Container 装配：提供三层特权管理器、Root/ADB Shell 后端、AndroidContainerFactory 引擎单例，并挂载平台无关公共模块
val containerAndroidModule = module {
    single { RootShellBackend() }
    single { AndroidPrivilegeManager(androidContext(), get(), getOrNull<AdbShellExecutor>()) }
    single<HostPrivilegeGateway> { get<AndroidPrivilegeManager>() }
    single<AndroidPrivilegeRepository> { get<AndroidPrivilegeManager>() }
    single<PrivilegedShellExecutor> { AndroidPrivilegedShellExecutor(get(), get(), getOrNull<AdbShellExecutor>()) }
    single {
        AndroidContainerFactory.create(
            context = androidContext(),
            adbExecutor = getOrNull<AdbShellExecutor>(),
            rootBackend = get(),
            privilegeGateway = get(),
        )
    }
}
