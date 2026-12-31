package com.mine.mio.infra

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.os.Process
import android.os.SystemClock
import com.mine.mio.feature.logcat.CrashReportStore
import kotlin.system.exitProcess

// 崩溃守护：全局未捕获异常钩子，留档后交还系统默认处理器；下次启动进崩溃兜底页。不依赖 Koin
object CrashGuard {

    fun install(app: Application) {
        val store = CrashReportStore(app)
        val installedAtElapsedMs = SystemClock.elapsedRealtime()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // 留档尽力而为：自身任何异常都不得阻断交还系统
            try {
                store.recordCrash(thread.name, error)
            } catch (_: Throwable) {
                // 静默吞掉：垂死进程无从二次报错
            }
            runCatching {
                markUncaughtEarlyCrashIfEligible(app, installedAtElapsedMs)
            }
            if (previousHandler != null) {
                previousHandler.uncaughtException(thread, error)
            } else {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
        }
    }

    // 仅在仍处于启动期（boot_in_progress）或安装钩子后尚未跨过稳定窗口时记为早期崩溃，
    // 既能捕获 prepareBeforeUi 之前发生的崩溃，也避免稳定运行数小时后的晚发崩溃被误判为冷启动崩溃环。
    internal fun shouldMarkUncaughtEarlyCrash(
        bootInProgress: Boolean,
        elapsedSinceInstallMs: Long,
        stabilityWindowMs: Long = ColdStartBootstrapCoordinator.STABILITY_WINDOW_MS,
    ): Boolean = bootInProgress || elapsedSinceInstallMs < stabilityWindowMs

    // 垂死进程写未捕获崩溃标志必须同步落盘，轻量且零 Koin 依赖
    @SuppressLint("ApplySharedPref")
    private fun markUncaughtEarlyCrashIfEligible(app: Application, installedAtElapsedMs: Long) {
        val prefs = app.getSharedPreferences(BOOTSTRAP_PREFS_NAME, Context.MODE_PRIVATE)
        val bootInProgress = prefs.getBoolean(KEY_BOOT_IN_PROGRESS, false)
        val elapsedSinceInstallMs = SystemClock.elapsedRealtime() - installedAtElapsedMs
        markUncaughtEarlyCrashInternal(prefs, bootInProgress, elapsedSinceInstallMs)
    }

    @SuppressLint("ApplySharedPref")
    internal fun markUncaughtEarlyCrashForTest(
        app: Application,
        bootInProgress: Boolean,
        elapsedSinceInstallMs: Long,
    ) {
        val prefs = app.getSharedPreferences(BOOTSTRAP_PREFS_NAME, Context.MODE_PRIVATE)
        markUncaughtEarlyCrashInternal(prefs, bootInProgress, elapsedSinceInstallMs)
    }

    @SuppressLint("ApplySharedPref")
    private fun markUncaughtEarlyCrashInternal(
        prefs: android.content.SharedPreferences,
        bootInProgress: Boolean,
        elapsedSinceInstallMs: Long,
    ) {
        if (shouldMarkUncaughtEarlyCrash(bootInProgress, elapsedSinceInstallMs)) {
            prefs.edit()
                .putBoolean(KEY_UNCAUGHT_EARLY_CRASH, true)
                .commit()
        }
    }
}
