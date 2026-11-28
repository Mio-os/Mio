package com.mine.mio.core.workenv.android

import com.mine.mio.core.workenv.di.workenvCoreModule
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

// Android 侧 WorkEnv 装配：提供 AndroidWorkEnvFactory 引擎单例并挂载平台无关公共模块
val workenvAndroidModule = module {
    single { AndroidWorkEnvFactory.create(androidContext()) }
    includes(workenvCoreModule)
}
