package com.mine.mio.feature.logcat.di

import com.mine.mio.feature.logcat.CrashFallbackViewModel
import com.mine.mio.feature.logcat.CrashReportStore
import com.mine.mio.feature.logcat.LogcatRecorder
import com.mine.mio.feature.logcat.LogcatViewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val logcatModule = module {
    // App 级录制引擎（单例）：录制生命周期随进程，不随页面进出
    single { LogcatRecorder(get()) }
    // 崩溃留档存取（单例）：CrashGuard（app 壳）写、兜底调试页读，状态全在磁盘同一目录
    single { CrashReportStore(get()) }
    viewModelOf(::LogcatViewModel)
    viewModelOf(::CrashFallbackViewModel)
}
