package com.mine.minechat.feature.datamanage

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.Gravity
import android.widget.TextView

/**
 * 独立进程里的“重启跳板”：主进程调用 startActivity 后立即退出，
 * 本 Activity 仍存活，等旧 PID 结束后再拉起 MainActivity。
 * 它是可见 Activity，所以不受 Android 15+ 的 PendingIntent 后台启动限制。
 */
class RestartActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 必须是真正可见、已绘制的 Activity：Android 15+ 只对“可见窗口”放行 Activity 启动。
        // 透明/无内容主题会被系统判为 callingUidHasVisibleActivity=false，仍走 BAL_BLOCK。
        setContentView(TextView(this).apply {
            text = getString(R.string.datamanage_restarting)
            gravity = Gravity.CENTER
            textSize = 16f
        })
    }

    override fun onResume() {
        super.onResume()
        if (started) return
        started = true
        val oldPid = intent.getIntExtra(EXTRA_OLD_PID, -1)
        // 等窗口真正显示、旧进程退出后再拉起 MainActivity。
        handler.postDelayed({ launchWhenOldProcessGone(oldPid, 0) }, 300)
    }

    private fun launchWhenOldProcessGone(oldPid: Int, attempt: Int) {
        if (oldPid > 0 && isProcessAlive(oldPid)) {
            if (attempt < 20) {
                handler.postDelayed({ launchWhenOldProcessGone(oldPid, attempt + 1) }, 100)
                return
            }
            runCatching { Process.killProcess(oldPid) }
            handler.postDelayed({ launchMain() }, 150)
            return
        }
        launchMain()
    }

    private fun launchMain() {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            runCatching { startActivity(launch) }
        }
        finish()
    }

    private fun isProcessAlive(pid: Int): Boolean {
        val manager = getSystemService(ActivityManager::class.java)
        return manager.runningAppProcesses?.any { it.pid == pid } == true
    }

    companion object {
        const val EXTRA_OLD_PID = "restart_old_pid"
    }
}