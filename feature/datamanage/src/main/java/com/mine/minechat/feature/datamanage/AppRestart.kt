package com.mine.minechat.feature.datamanage

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import kotlin.system.exitProcess

// 进程级重启：先拉起独立进程的 RestartActivity 跳板，再结束当前进程。
internal object AppRestart {

    fun restart(context: Context) {
        val intent = Intent(context, RestartActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(RestartActivity.EXTRA_OLD_PID, Process.myPid())
        }
        runCatching { context.startActivity(intent) }
        // 给跳板进程启动和 startActivity 的 binder 事务留足时间，再杀主进程；跳板在 :restart 进程存活。
        Handler(Looper.getMainLooper()).postDelayed({ exitProcess(0) }, 500)
    }
}