package com.mine.mio.debug

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.util.Base64
import android.util.Log
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.kernel.AgentKernel
import com.mine.mio.core.kernel.KernelEvent
import com.mine.mio.core.device.DeviceOpResult
import com.mine.mio.core.mobile.VirtualDisplayController
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.Goal
import com.mine.mio.platform.rustcore.AndroidRustHostBridge
import com.mine.mio.platform.rustcore.MioRustNative
import com.mine.mio.platform.rustcore.RustEmbeddedRuntime
import com.mine.mio.server.LocalNodeServerConfigStore
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

// 内核 Debug 广播接收器：不经过 UI，直接从 ADB 调内核全部接口（debug 构建才生效）。
// 用法：`adb logcat -s KernelDebug` 开着，再 `adb shell am broadcast -a com.mine.mio.DEBUG_*`（各 action 见下方 handle）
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
                is KernelEvent.OutputReady -> Log.i(TAG, "  [$sid] OUTPUT_READY id=${event.outputId} artifacts=${event.artifacts.size}")
                is KernelEvent.ThinkingDelta -> Log.i(TAG, "  🧠 [$sid] THINK: ${event.text.take(80)}")
                is KernelEvent.ToolCallStarted -> Log.i(TAG, "  🔧 [$sid] TOOL: ${event.name}(${event.arguments.take(60)})")
                is KernelEvent.ToolCallResult -> Log.i(TAG, "  🔧 [$sid] RESULT: ${event.name} err=${event.isError} ${event.result.take(80)}")
                is KernelEvent.StepEnded -> Log.i(TAG, "  ⬆️ [$sid] STEP_${event.step}_END")
                is KernelEvent.TurnEnded -> Log.i(TAG, "🏁 [$sid] TURN_END messageId=${event.messageId}")
                is KernelEvent.TurnFailed -> Log.i(TAG, "❌ [$sid] TURN_FAILED ${event.message.take(60)}")
                is KernelEvent.NodeStarted -> Log.i(TAG, "  🔷 [$sid] NODE_START ${event.name}")
                is KernelEvent.NodeEnded -> Log.i(TAG, "  🔶 [$sid] NODE_END ${event.name}")
                is KernelEvent.ActivityStarted -> Log.i(TAG, "  🔌 [$sid] ACTIVITY_START ${event.hookId}/${event.stage}: ${event.label}")
                is KernelEvent.ActivityEnded -> Log.i(TAG, "  🔌 [$sid] ACTIVITY_END ${event.hookId}/${event.stage}")
                is KernelEvent.HookExecuted -> Log.i(TAG, "  🪝 [$sid] HOOK ${event.hookId} ${event.event} ${event.outcome} (${event.durationMs}ms)")
                is KernelEvent.ModelChanged -> Log.i(TAG, "  🔁 [$sid] MODEL ${event.fromModelId.take(12)} → ${event.toModelId.take(12)}")
                is KernelEvent.PartsSnapshot -> {} // 高频快照，不打日志防刷屏
                is KernelEvent.PartDeltas -> {} // 高频增量（每 delta 一次），不打日志防刷屏
                is KernelEvent.LiveStats -> {} // 高频实时统计（每 delta 一次），同上不打
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) return

        val delivery = goAsync()
        scope.launch {
            try {
                val action = intent.action ?: ""
                if (action == "com.mine.mio.DEBUG_RUST_SMOKE") {
                    runRustSmoke(context)
                    return@launch
                }
                if (action == "com.mine.mio.DEBUG_VIRTUAL_DISPLAY_SMOKE") {
                    runVirtualDisplaySmoke(context)
                    return@launch
                }
                if (action == "com.mine.mio.DEBUG_SEED_MOCK") {
                    DebugMockSeeder.seed(context, intent)
                    return@launch
                }
                if (action == "com.mine.mio.DEBUG_HARNESS_INFO") {
                    DebugMockSeeder.logHarnessInfo()
                    return@launch
                }
                if (action == "com.mine.mio.DEBUG_SET_CLIPBOARD") {
                    val b64 = intent.getStringExtra("b64")
                    val text = if (!b64.isNullOrEmpty()) {
                        String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
                    } else {
                        intent.getStringExtra("text") ?: ""
                    }
                    withContext(Dispatchers.Main) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("mio_qa", text))
                    }
                    Log.i(TAG, "✅ SET_CLIPBOARD chars=${text.length}")
                    return@launch
                }
                if (action == "com.mine.mio.DEBUG_SEND_MESSAGE") {
                    val sessionId = intent.getStringExtra("sessionId") ?: ""
                    val text = intent.getStringExtra("text") ?: ""
                    if (sessionId.isBlank() || text.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId 或 text"); return@launch }
                    val runId = GlobalContext.get().get<MioApi>().agent.commands
                        .submitExternal(sessionId, listOf(ChatMessagePart.Text(text)))
                    Log.i(TAG, "✅ SEND_MESSAGE runId=$runId")
                    return@launch
                }
                if (!LocalNodeServerConfigStore.isJvmLocalKernelFast(context)) {
                    Log.w(TAG, "⚠️ 当前运行在嵌入式 Rust 核，跳过仅支持 JVM AgentRuntime 的调试广播：$action")
                    return@launch
                }
                val kernel = GlobalContext.get().get<com.mine.mio.core.runtime.AgentRuntime>().awaitReady()
                ensureEventCollector(kernel)
                handle(action, intent, kernel)
            } catch (e: Exception) {
                Log.e(TAG, "❌ ${e.message}", e)
            } finally { delivery.finish() }
        }
    }

    private fun runRustSmoke(context: Context) {
        val t0 = System.currentTimeMillis()
        val proto = MioRustNative.protocolVersion()
        Log.i(TAG, "🦀 RUST_SMOKE libmio_ffi.so loaded! protocolVersion=$proto")
        val smokeDir = File(context.cacheDir, "rust_smoke_${System.currentTimeMillis()}")
        val bridge = runCatching { GlobalContext.get().get<AndroidRustHostBridge>() }
            .getOrElse { AndroidRustHostBridge(workenvCapsProvider = { listOf("workenv.proot") }) }
        val runtime = RustEmbeddedRuntime()
        val started = runtime.start(
            dataDir = smokeDir,
            nodeName = "PEFM00-Rust-Smoke",
            explicitToken = "smoke-tok-1",
            host = "127.0.0.1",
            port = 0,
            bridge = bridge,
        ).getOrThrow()
        try {
            val health = httpGet("${started.baseUrl}/api/v1/health", null)
            val info = httpGet("${started.baseUrl}/api/v1/info", started.token)
            val catalog = httpGet("${started.baseUrl}/api/v1/tools/catalog", started.token)
            val putProvider = httpPut(
                "${started.baseUrl}/api/v1/providers/p_ks_test",
                started.token,
                """{"id":"p_ks_test","name":"KeystoreProbe","type":"OpenAI","baseUrl":"https://api.example.com/v1","apiKey":"sk-android-keystore-verify","path":"","enabled":true,"kind":"MODEL","thinkingPassback":true}""",
            )
            val getProvider = httpGet("${started.baseUrl}/api/v1/providers/p_ks_test", started.token)
            val elapsed = System.currentTimeMillis() - t0
            Log.i(TAG, "🦀 RUST_SMOKE HEALTH: $health")
            Log.i(TAG, "🦀 RUST_SMOKE INFO: $info")
            Log.i(TAG, "🦀 RUST_SMOKE CATALOG_LEN=${catalog.length}")
            Log.i(TAG, "🦀 RUST_SMOKE KEYSTORE_PUT=$putProvider GET_HAS_KEY=${getProvider.contains("sk-android-keystore-verify")}")
            Log.i(TAG, "✅ RUST_SMOKE_PASS port=${started.port} elapsedMs=$elapsed")
        } finally {
            runtime.stop()
            smokeDir.deleteRecursively()
        }
    }

    private suspend fun runVirtualDisplaySmoke(context: Context) {
        val t0 = System.currentTimeMillis()
        val ctrl = runCatching { GlobalContext.get().get<VirtualDisplayController>() }
            .getOrElse { VirtualDisplayController(context.applicationContext) }
        val displayId = ctrl.ensureStarted(720, 1280, 320).getOrThrow()
        Log.i(TAG, "🖥️ VD_SMOKE created displayId=$displayId")
        try {
            val launch = ctrl.launchApp("com.android.settings")
            Log.i(TAG, "🖥️ VD_SMOKE launch=$launch")
            delay(1_500L)
            val shotFile = File(context.cacheDir, "vd_smoke_${System.currentTimeMillis()}.jpg")
            val shot = ctrl.captureFrame(shotFile)
            val shotSize = if (shotFile.isFile) shotFile.length() else 0L
            Log.i(TAG, "🖥️ VD_SMOKE capture=$shot bytes=$shotSize")
            val tap = ctrl.tap(360, 640)
            val swipe = ctrl.swipe("up", 0.4f)
            val back = ctrl.systemAction("back")
            Log.i(TAG, "🖥️ VD_SMOKE input tap=$tap swipe=$swipe back=$back")
            val ok = shot is DeviceOpResult.Ok && shotSize > 2_000L && tap is DeviceOpResult.Ok && swipe is DeviceOpResult.Ok
            val elapsed = System.currentTimeMillis() - t0
            if (ok) {
                Log.i(TAG, "✅ VD_SMOKE_PASS displayId=$displayId bytes=$shotSize elapsedMs=$elapsed")
            } else {
                Log.e(TAG, "❌ VD_SMOKE_FAIL displayId=$displayId bytes=$shotSize")
            }
            runCatching { shotFile.delete() }
        } finally {
            ctrl.release()
            Log.i(TAG, "🖥️ VD_SMOKE released displayId=$displayId")
        }
    }

    private fun httpGet(url: String, token: String?): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 5000
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
        }
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    private fun httpPut(url: String, token: String, body: String): Int {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            doOutput = true
            connectTimeout = 5000
            readTimeout = 5000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        runCatching { conn.inputStream.close() }
        return code
    }

    private suspend fun handle(action: String, intent: Intent, kernel: AgentKernel) {
        when (action) {
            "com.mine.mio.DEBUG_CREATE_SESSION" -> {
                val assistantId = intent.getStringExtra("assistantId") ?: ""
                if (assistantId.isBlank()) { Log.e(TAG, "❌ 缺少 assistantId"); return }
                val sessionId = kernel.createSession(assistantId)
                if (sessionId != null) {
                    Log.i(TAG, "✅ CREATE_SESSION sessionId=$sessionId")
                } else {
                    Log.e(TAG, "❌ 助手不存在: $assistantId")
                }
            }

            "com.mine.mio.DEBUG_SEND_MESSAGE" -> {
                val sessionId = intent.getStringExtra("sessionId") ?: ""
                val text = intent.getStringExtra("text") ?: ""
                if (sessionId.isBlank() || text.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId 或 text"); return }
                val runId = GlobalContext.get().get<MioApi>().agent.commands
                    .submitExternal(sessionId, listOf(ChatMessagePart.Text(text)))
                Log.i(TAG, "✅ SEND_MESSAGE runId=$runId")
            }

            "com.mine.mio.DEBUG_CANCEL" -> {
                val sessionId = intent.getStringExtra("sessionId") ?: ""
                if (sessionId.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId"); return }
                val cancelled = kernel.cancelSession(sessionId)
                Log.i(TAG, if (cancelled != null) "✅ CANCEL runId=${cancelled.value.take(8)}" else "ℹ️ 没有在飞 run")
            }

            "com.mine.mio.DEBUG_STATUS" -> {
                val sessionId = intent.getStringExtra("sessionId") ?: ""
                if (sessionId.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId"); return }
                val view = kernel.observe(sessionId).value
                Log.i(TAG, "📊 mode=${view.mode} turn=${view.activeTurn} step=${view.activeStep} pending=${view.pendingCount} interrupted=${view.interrupted}")
            }

            "com.mine.mio.DEBUG_RUNS" -> {
                val runs = kernel.runs()
                if (runs.isEmpty()) { Log.i(TAG, "📋 没有 run 记录"); return }
                runs.takeLast(10).forEach { r ->
                    Log.i(TAG, "📋 run=${r.runId.value.take(8)} state=${r.state} turn=${r.turn} step=${r.step} result=${r.resultMessageId?.take(8) ?: "null"}")
                }
            }

            "com.mine.mio.DEBUG_LIST_ASSISTANTS" -> {
                val assistants = kernel.listAssistants()
                if (assistants.isEmpty()) { Log.i(TAG, "📋 没有助手"); return }
                assistants.forEach { a -> Log.i(TAG, "👤 助手 id=${a.id} name=${a.name}") }
            }

            "com.mine.mio.DEBUG_LIST_SESSIONS" -> {
                val assistantId = intent.getStringExtra("assistantId")
                val sessions = kernel.listSessions(assistantId)
                if (sessions.isEmpty()) { Log.i(TAG, "📋 没有会话"); return }
                sessions.forEach { s -> Log.i(TAG, "💬 会话 id=${s.id} title=${s.title.take(20)} type=${s.sessionType} depth=${s.depth}") }
            }

            "com.mine.mio.DEBUG_GET_TIMELINE" -> {
                val sessionId = intent.getStringExtra("sessionId") ?: ""
                if (sessionId.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId"); return }
                val messages = kernel.getTimeline(sessionId)
                if (messages.isEmpty()) { Log.i(TAG, "📋 会话没有消息"); return }
                messages.takeLast(5).forEach { m ->
                    val text = m.parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }.take(60)
                    Log.i(TAG, "  ${m.role} id=${m.id.take(8)}: $text")
                }
            }

            "com.mine.mio.DEBUG_DELETE_SESSION" -> {
                val sessionId = intent.getStringExtra("sessionId") ?: ""
                if (sessionId.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId"); return }
                kernel.deleteSession(sessionId)
                Log.i(TAG, "✅ DELETE_SESSION $sessionId")
            }

            "com.mine.mio.DEBUG_SET_GOAL" -> {
                val sessionId = intent.getStringExtra("sessionId") ?: ""
                val text = intent.getStringExtra("text") ?: ""
                val maxTurns = intent.getIntExtra("maxTurns", 10)
                if (sessionId.isBlank() || text.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId 或 text"); return }
                kernel.goalFor(sessionId).set(sessionId, Goal(text = text, maxTurns = maxTurns))
                Log.i(TAG, "✅ SET_GOAL text=$text maxTurns=$maxTurns")
            }

            else -> Log.w(TAG, "⚠️ 未知 action: $action")
        }
    }
}
