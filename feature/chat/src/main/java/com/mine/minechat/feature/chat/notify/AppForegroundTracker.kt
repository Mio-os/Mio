package com.mine.minechat.feature.chat.notify

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 应用前后台判定（2026-09-25 生成通知）：自建 [Application.ActivityLifecycleCallbacks]，
 * **不引 `lifecycle-process`**——那要多一笔版本目录 + 模块依赖，且其 ON_STOP 带 ~700ms 去抖
 * （DelayableLifecycleOwner），对「正在生成要不要出进度条」这条可控热路径是多余变量。
 *
 * 判定 = 已 start 未 stop 的 Activity 计数 > 0（配 `onActivityStarted/Stopped` 而非 Resumed/Paused：
 * 配置变更、半透明页覆盖等场景下 Started 更贴近「用户还在应用里」）。
 *
 * ⚠ **构造期必须补种初始值**：本类是 Koin 单例，首次求值可能晚于 `MainActivity.onStart`
 * （首个聊天页组合时才创建）——此时计数仍是 0，若直接以 false 起步，前台生成会误判成后台、
 * 弹出本该只在后台出现的进度条（真机矩阵 ② 明确要求「前台期间无 ongoing 通知」）。
 * 故构造时用 [ActivityManager.getMyMemoryState] 读一次本进程重要度兜底，之后全由回调纠正。
 *
 * 线程契约：一切读写都在主线程（回调本就在主线程，订阅方是宿主的主线程 collect）。
 */
internal class AppForegroundTracker(private val app: Application) : Application.ActivityLifecycleCallbacks {

    private var startedCount = 0

    private val _isForeground = MutableStateFlow(seedFromProcessImportance())

    /** 应用是否在前台（主线程读；宿主/通知器订阅）。 */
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

    /** 进程重要度兜底：VISIBLE 及更高（FOREGROUND / VISIBLE）都算「用户看得见」。 */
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