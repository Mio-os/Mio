package com.mine.mio.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mine.mio.core.model.log.MineLog
import org.koin.core.context.GlobalContext

// 流体云通知内部按钮接收器（exported=false）：将允许/拒绝/停止/划掉事件回传给进程级协调器。
class AgentLiveUpdateActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val coordinator = GlobalContext.getOrNull()?.getOrNull<AgentLiveUpdateCoordinator>() ?: return
        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        when (intent.action) {
            ACTION_APPROVE_ONCE -> {
                val requestId = intent.getStringExtra(EXTRA_REQUEST_ID) ?: return
                coordinator.handleApprovalAction(sessionId, requestId, allow = true, rememberPattern = null)
            }
            ACTION_APPROVE_REMEMBER -> {
                val requestId = intent.getStringExtra(EXTRA_REQUEST_ID) ?: return
                val pattern = intent.getStringExtra(EXTRA_REMEMBER_PATTERN)
                coordinator.handleApprovalAction(sessionId, requestId, allow = true, rememberPattern = pattern)
            }
            ACTION_DENY -> {
                val requestId = intent.getStringExtra(EXTRA_REQUEST_ID) ?: return
                coordinator.handleApprovalAction(sessionId, requestId, allow = false, rememberPattern = null)
            }
            ACTION_STOP -> {
                if (sessionId.isNotBlank()) coordinator.handleStopAction(sessionId)
            }
            ACTION_DISMISSED -> coordinator.handleDismissed()
            else -> MineLog.w(TAG, "忽略未知流体云通知动作：${intent.action}")
        }
    }

    companion object {
        private const val TAG = "AgentLiveUpdateAction"
        const val ACTION_APPROVE_ONCE = "com.mine.mio.notify.ACTION_APPROVE_ONCE"
        const val ACTION_APPROVE_REMEMBER = "com.mine.mio.notify.ACTION_APPROVE_REMEMBER"
        const val ACTION_DENY = "com.mine.mio.notify.ACTION_DENY"
        const val ACTION_STOP = "com.mine.mio.notify.ACTION_STOP"
        const val ACTION_DISMISSED = "com.mine.mio.notify.ACTION_DISMISSED"

        const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_REQUEST_ID = "request_id"
        const val EXTRA_REMEMBER_PATTERN = "remember_pattern"
    }
}
