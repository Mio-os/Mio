package com.mine.minechat.infra

import android.app.Application
import android.os.Process
import com.mine.minechat.feature.logcat.CrashReportStore
import kotlin.system.exitProcess

// 崩溃守护：全局未捕获异常钩子，留档后交还系统默认处理器；下次启动进崩溃兜底页。不依赖 Koin
object CrashGuard {

    fun install(app: Application) {
        val store = CrashReportStore(app)
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // 留档尽力而为：自身任何异常都不得阻断交还系统
            try {
                store.recordCrash(thread.name, error)
            } catch (_: Throwable) {
                // 静默吞掉：垂死进程无从二次报错
            }
            if (previousHandler != null) {
                previousHandler.uncaughtException(thread, error)
            } else {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
        }
    }
}
