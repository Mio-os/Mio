package com.mine.mio.core.workenv.android

import com.mine.mio.core.domain.workenv.AdbShellExecutor
import com.mine.mio.core.domain.workenv.AndroidPrivilegeRepository
import com.mine.mio.core.domain.workenv.PrivilegedShellExecutor
import com.mine.mio.core.workenv.di.workenvCoreModule
import com.mine.mio.core.workenv.env.HostPrivilegeGateway
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// Android 侧 WorkEnv 装配：提供三层特权管理器、Root/ADB Shell 后端、AndroidWorkEnvFactory 引擎单例，并挂载平台无关公共模块
val workenvAndroidModule = module {
    single { RootShellBackend() }
    single { AndroidPrivilegeManager(androidContext(), get(), getOrNull<AdbShellExecutor>()) }
    single<HostPrivilegeGateway> { get<AndroidPrivilegeManager>() }
    single<AndroidPrivilegeRepository> { get<AndroidPrivilegeManager>() }
    single<PrivilegedShellExecutor> { AndroidPrivilegedShellExecutor(get(), get(), getOrNull<AdbShellExecutor>()) }
    single {
        AndroidWorkEnvFactory.create(
            context = androidContext(),
            adbExecutor = getOrNull<AdbShellExecutor>(),
            rootBackend = get(),
            privilegeGateway = get(),
        )
    }
    includes(workenvCoreModule)
}
