package com.mine.minechat.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.util.Log
import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.KernelEvent
import com.mine.minechat.core.kernel.RunSource
import com.mine.minechat.core.kernel.TurnRequest
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.Goal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * 内核 Debug 广播接收器：**不经过 UI，直接从 ADB 调内核的全部接口**。
 *
 * debug 构建才生效（release 静默 return）。自动启动事件流收集器（logcat 实时看流式输出）。
 *
 * ADB 命令速查（先 `adb logcat -s KernelDebug` 开着，再发广播）：
 * ```
 * # 建会话（assistantId 从 App 里查）
 * adb shell am broadcast -a com.mine.minechat.DEBUG_CREATE_SESSION --es assistantId "<id>"
 *
 * # 发消息（不需要 UI，内核直接跑一轮；流式输出看 logcat）
 * adb shell am broadcast -a com.mine.minechat.DEBUG_SEND_MESSAGE --es sessionId "<sid>" --es text "你好"
 *
 * # 查状态
 * adb shell am broadcast -a com.mine.minechat.DEBUG_STATUS --es sessionId "<sid>"
 *
 * # 取消
 * adb shell am broadcast -a com.mine.minechat.DEBUG_CANCEL --es sessionId "<sid>"
 *
 * # 列所有 run
 * adb shell am broadcast -a com.mine.minechat.DEBUG_RUNS
 *
 * # 删会话
 * adb shell am broadcast -a com.mine.minechat.DEBUG_DELETE_SESSION --es sessionId "<sid>"
 *
 * # 设目标（P5 自主续跑）
 * adb shell am broadcast -a com.mine.minechat.DEBUG_SET_GOAL --es sessionId "<sid>" --es text "整理知识库" --ei maxTurns 5
 * ```
 */
class KernelDebugReceiver : BroadcastReceiver() {

    companion object {
        const val TAG = "KernelDebug"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var eventCollector: kotlinx.coroutines.Job? = null

        fun ensureEventCollector(kernel: AgentKernel) {
            if (eventCollector?.isActive == true) return
            eventCollector = scope.launch {
                kernel.events.collect { event -> logEvent(event) }
            }
            Log.i(TAG, "📡 事件流收集器已启动")
        }

        private fun logEvent(event: KernelEvent) {
            val sid = event.sessionId.take(8)
            when (event) {
                is KernelEvent.TurnStarted -> Log.i(TAG, "▶️ [$sid] TURN_START run=${event.runId.value.take(8)}")
                is KernelEvent.StepStarted -> Log.i(TAG, "  ⬇️ [$sid] STEP_${event.step}")
                is KernelEvent.TextDelta -> Log.i(TAG, "  📥 [$sid] TEXT: ${event.text}")
                is KernelEvent.ThinkingDelta -> Log.i(TAG, "  🧠 [$sid] THINK: ${event.text.take(80)}")
                is KernelEvent.ToolCallStarted -> Log.i(TAG, "  🔧 [$sid] TOOL: ${event.name}(${event.arguments.take(60)})")
                is KernelEvent.ToolCallResult -> Log.i(TAG, "  🔧 [$sid] RESULT: ${event.name} err=${event.isError} ${event.result.take(80)}")
                is KernelEvent.StepEnded -> Log.i(TAG, "  ⬆️ [$sid] STEP_${event.step}_END")
                is KernelEvent.TurnEnded -> Log.i(TAG, "🏁 [$sid] TURN_END messageId=${event.messageId}")
                is KernelEvent.TurnFailed -> Log.i(TAG, "❌ [$sid] TURN_FAILED ${event.message.take(60)}")
                is KernelEvent.NodeStarted -> Log.i(TAG, "  🔷 [$sid] NODE_START ${event.name}")
                is KernelEvent.NodeEnded -> Log.i(TAG, "  🔶 [$sid] NODE_END ${event.name}")
                is KernelEvent.PartsSnapshot -> {} // 高频快照（每 delta 一次），不打日志防刷屏
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) return

        val kernel = try {
            GlobalContext.get().get<AgentKernel>()
        } catch (e: Exception) {
            Log.e(TAG, "❌ 内核不可用（Koin 未初始化或宿主未创建）：${e.message}")
            return
        }

        ensureEventCollector(kernel)
        scope.launch {
            try {
                handle(intent.action ?: "", intent, kernel)
            } catch (e: Exception) {
                Log.e(TAG, "❌ ${e.message}")
            }
        }
    }

    private suspend fun handle(action: String, intent: Intent, kernel: AgentKernel) {
        when (action) {
            "com.mine.minechat.DEBUG_CREATE_SESSION" -> {
                val assistantId = intent.getStringExtra("assistantId") ?: ""
                if (assistantId.isBlank()) { Log.e(TAG, "❌ 缺少 assistantId"); return }
                val sessionId = kernel.createSession(assistantId)
                if (sessionId != null) {
                    Log.i(TAG, "✅ CREATE_SESSION sessionId=$sessionId")
                } else {
                    Log.e(TAG, "❌ 助手不存在: $assistantId")
                }
            }

            "com.mine.minechat.DEBUG_SEND_MESSAGE" -> {
                val sessionId = intent.getStringExtra("sessionId") ?: ""
                val text = intent.getStringExtra("text") ?: ""
                if (sessionId.isBlank() || text.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId 或 text"); return }
                val runId = kernel.submit(TurnRequest.Send(sessionId, listOf(ChatMessagePart.Text(text)), source = RunSource.EXTERNAL))
                Log.i(TAG, "✅ SEND_MESSAGE runId=${runId.value}")
            }

            "com.mine.minechat.DEBUG_CANCEL" -> {
                val sessionId = intent.getStringExtra("sessionId") ?: ""
                if (sessionId.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId"); return }
                val cancelled = kernel.cancelSession(sessionId)
                Log.i(TAG, if (cancelled != null) "✅ CANCEL runId=${cancelled.value.take(8)}" else "ℹ️ 没有在飞 run")
            }

            "com.mine.minechat.DEBUG_STATUS" -> {
                val sessionId = intent.getStringExtra("sessionId") ?: ""
                if (sessionId.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId"); return }
                val view = kernel.observe(sessionId).value
                Log.i(TAG, "📊 state=${view.state} turn=${view.activeTurn} step=${view.activeStep} queued=${view.queued} interrupted=${view.interrupted}")
            }

            "com.mine.minechat.DEBUG_RUNS" -> {
                val runs = kernel.runs()
                if (runs.isEmpty()) { Log.i(TAG, "📋 没有 run 记录"); return }
                runs.takeLast(10).forEach { r ->
                    Log.i(TAG, "📋 run=${r.runId.value.take(8)} state=${r.state} turn=${r.turn} step=${r.step} result=${r.resultMessageId?.take(8) ?: "null"}")
                }
            }

            "com.mine.minechat.DEBUG_LIST_ASSISTANTS" -> {
                val assistants = kernel.listAssistants()
                if (assistants.isEmpty()) { Log.i(TAG, "📋 没有助手"); return }
                assistants.forEach { a -> Log.i(TAG, "👤 助手 id=${a.id} name=${a.name} model=${a.modelId?.take(8)}") }
            }

            "com.mine.minechat.DEBUG_LIST_SESSIONS" -> {
                val assistantId = intent.getStringExtra("assistantId")
                val sessions = kernel.listSessions(assistantId)
                if (sessions.isEmpty()) { Log.i(TAG, "📋 没有会话"); return }
                sessions.forEach { s -> Log.i(TAG, "💬 会话 id=${s.id} title=${s.title.take(20)} type=${s.sessionType} depth=${s.depth}") }
            }

            "com.mine.minechat.DEBUG_GET_TIMELINE" -> {
                val sessionId = intent.getStringExtra("sessionId") ?: ""
                if (sessionId.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId"); return }
                val messages = kernel.getTimeline(sessionId)
                if (messages.isEmpty()) { Log.i(TAG, "📋 会话没有消息"); return }
                messages.takeLast(5).forEach { m ->
                    val text = m.parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }.take(60)
                    Log.i(TAG, "  ${m.role} id=${m.id.take(8)}: $text")
                }
            }

            "com.mine.minechat.DEBUG_DELETE_SESSION" -> {
                val sessionId = intent.getStringExtra("sessionId") ?: ""
                if (sessionId.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId"); return }
                kernel.deleteSession(sessionId)
                Log.i(TAG, "✅ DELETE_SESSION $sessionId")
            }

            "com.mine.minechat.DEBUG_SET_GOAL" -> {
                val sessionId = intent.getStringExtra("sessionId") ?: ""
                val text = intent.getStringExtra("text") ?: ""
                val maxTurns = intent.getIntExtra("maxTurns", 10)
                if (sessionId.isBlank() || text.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId 或 text"); return }
                kernel.goalFor(sessionId).set(sessionId, Goal(text = text, maxTurns = maxTurns))
                Log.i(TAG, "✅ SET_GOAL text=$text maxTurns=$maxTurns")
            }

            // P8 全订阅验证口：中途改采样——正在跑的循环下一步立刻用新温度
            "com.mine.minechat.DEBUG_SET_TEMPERATURE" -> {
                val sessionId = intent.getStringExtra("sessionId") ?: ""
                val temp = intent.getFloatExtra("temperature", -1f)
                if (sessionId.isBlank() || temp < 0) { Log.e(TAG, "❌ 缺少 sessionId 或 temperature"); return }
                kernel.updateSessionConfig(sessionId) { c ->
                    (c ?: com.mine.minechat.core.model.SessionConfig()).copy(temperature = temp)
                }
                Log.i(TAG, "✅ SET_TEMPERATURE $temp（下一步生效——订阅式）")
            }

            else -> Log.w(TAG, "⚠️ 未知 action: $action")
        }
    }
}
