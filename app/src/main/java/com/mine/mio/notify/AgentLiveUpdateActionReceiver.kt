package com.mine.mio.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.context.GlobalContext

// 流体云通知内部按钮接收器（exported=false）：使用 goAsync() 持有广播生命周期直至异步审批/停止 HTTP 请求完成。
class AgentLiveUpdateActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val coordinator = GlobalContext.getOrNull()?.getOrNull<AgentLiveUpdateCoordinator>() ?: return
        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID).orEmpty()
        val action = intent.action ?: return
        if (action == ACTION_DISMISSED) {
            coordinator.handleDismissed()
            return
        }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    when (action) {
                        ACTION_APPROVE_ONCE -> {
                            val requestId = intent.getStringExtra(EXTRA_REQUEST_ID) ?: return@withTimeoutOrNull
                            coordinator.handleApprovalActionSuspend(sessionId, requestId, allow = true, rememberPattern = null)
                        }
                        ACTION_APPROVE_REMEMBER -> {
                            val requestId = intent.getStringExtra(EXTRA_REQUEST_ID) ?: return@withTimeoutOrNull
                            val pattern = intent.getStringExtra(EXTRA_REMEMBER_PATTERN)
                            coordinator.handleApprovalActionSuspend(sessionId, requestId, allow = true, rememberPattern = pattern)
                        }
                        ACTION_DENY -> {
                            val requestId = intent.getStringExtra(EXTRA_REQUEST_ID) ?: return@withTimeoutOrNull
                            coordinator.handleApprovalActionSuspend(sessionId, requestId, allow = false, rememberPattern = null)
                        }
                        ACTION_STOP -> {
                            if (sessionId.isNotBlank()) coordinator.handleStopActionSuspend(sessionId)
                        }
                        else -> MineLog.w(TAG, "忽略未知流体云通知动作：$action")
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                MineLog.w(TAG, "流体云通知动作执行失败：$action", t)
            } finally {
                pending.finish()
            }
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
