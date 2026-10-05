package com.mine.minechat.infra

import android.app.Application
import android.os.Process
import com.mine.minechat.feature.logcat.CrashReportStore
import kotlin.system.exitProcess

/**
 * 崩溃守护：全局未捕获异常钩子（MineChatApp.attachBaseContext 最早安装）。
 * 垂死进程里任何未捕获异常都会走到这里：经 CrashReportStore 同步留档
 * （堆栈 + 抢救录制日志 + 系统缓冲转储 + 崩溃标记），再交还系统默认处理器
 * （保留系统「已停止」弹窗与进程收尾语义）。
 * 下次启动 MainActivity 检出标记 → 直接进崩溃兜底调试页（feature/logcat）。
 * 不依赖 Koin：自持 store 实例（纯文件操作、状态全在磁盘），崩溃点早于/位于 DI 装配也能留档。
 */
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
