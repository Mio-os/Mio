package com.mine.minechat.feature.chat.notify

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// 应用前后台判定：自建 ActivityLifecycleCallbacks（不引 lifecycle-process）；判定 = 已 start 未 stop 的 Activity 计数 > 0。
// ⚠ 构造期须补种初始值（Koin 单例首次求值可能晚于首个 Activity.onStart），用进程重要度兜底；一切读写都在主线程。
internal class AppForegroundTracker(private val app: Application) : Application.ActivityLifecycleCallbacks {

    private var startedCount = 0

    private val _isForeground = MutableStateFlow(seedFromProcessImportance())

    // 应用是否在前台（主线程读；宿主/通知器订阅）。
    val isForeground: StateFlow<Boolean> = _isForeground.asStateFlow()

    init {
        app.registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityStarted(activity: Activity) {
        if (startedCount++ == 0) _isForeground.value = true
    }

    override fun onActivityStopped(activity: Activity) {
        if (--startedCount <= 0) {
            startedCount = 0
            _isForeground.value = false
        }
    }

    // 进程重要度兜底：VISIBLE 及更高（FOREGROUND / VISIBLE）都算「用户看得见」。
    private fun seedFromProcessImportance(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit
}