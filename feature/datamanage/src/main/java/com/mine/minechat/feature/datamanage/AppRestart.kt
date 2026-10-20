package com.mine.minechat.feature.datamanage

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import kotlin.system.exitProcess

/**
 * 进程级重启：先把启动 Intent 交给 AlarmManager，再结束当前进程。
 * 直接 startActivity 后 exitProcess 会把刚拉起的 Activity 一起杀掉，所以必须由系统定时拉起。
 */
internal object AppRestart {

    fun restart(context: Context) {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
        if (launch != null) {
            val pending = PendingIntent.getActivity(
                context,
                0,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val alarm = context.getSystemService(AlarmManager::class.java)
            val trigger = SystemClock.elapsedRealtime() + 600
            val exact = runCatching {
                alarm.setExactAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    trigger,
                    pending,
                )
            }.isSuccess
            if (!exact) {
                // Android 12+ 没有精确闹钟权限时退回非精确；短延迟通常仍会很快拉起。
                runCatching {
                    alarm.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pending)
                }
            }
        }
        exitProcess(0)
    }
}