package com.mine.mio.debug

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.util.Base64
import android.util.Log
import com.mine.mio.core.device.DeviceOpResult
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.mobile.VirtualDisplayController
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.deleteTreeNoFollow
import com.mine.mio.platform.rustcore.AndroidRustHostBridge
import com.mine.mio.platform.rustcore.MioRustNative
import com.mine.mio.platform.rustcore.RustEmbeddedRuntime
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

// 内核 Debug 广播接收器：不经过 UI，直接从 ADB 调嵌入式 Rust 内核与 MioApi 接口（debug 构建才生效）。
class KernelDebugReceiver : BroadcastReceiver() {

    companion object {
        const val TAG = "KernelDebug"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    override fun onReceive(context: Context, intent: Intent) {
        val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) return

        val delivery = goAsync()
        scope.launch {
            try {
                when (val action = intent.action ?: "") {
                    "com.mine.mio.DEBUG_RUST_SMOKE" -> runRustSmoke(context)
                    "com.mine.mio.DEBUG_VIRTUAL_DISPLAY_SMOKE" -> runVirtualDisplaySmoke(context)
                    "com.mine.mio.DEBUG_SEED_MOCK" -> DebugMockSeeder.seed(context, intent)
                    "com.mine.mio.DEBUG_HARNESS_INFO" -> DebugMockSeeder.logHarnessInfo()
                    "com.mine.mio.DEBUG_SET_CLIPBOARD" -> {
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
                    }
                    "com.mine.mio.DEBUG_SEND_MESSAGE" -> {
                        val sessionId = intent.getStringExtra("sessionId") ?: ""
                        val text = intent.getStringExtra("text") ?: ""
                        if (sessionId.isBlank() || text.isBlank()) {
                            Log.e(TAG, "❌ 缺少 sessionId 或 text")
                            return@launch
                        }
                        val runId = GlobalContext.get().get<MioApi>().agent.commands
                            .submitExternal(sessionId, listOf(ChatMessagePart.Text(text)))
                        Log.i(TAG, "✅ SEND_MESSAGE runId=$runId")
                    }
                    "com.mine.mio.DEBUG_CREATE_SESSION" -> {
                        val assistantId = intent.getStringExtra("assistantId") ?: ""
                        val api = GlobalContext.get().get<MioApi>()
                        val created = api.chat.sessions.createSession(
                            ChatSession(id = UUID.randomUUID().toString(), title = "", assistantId = assistantId),
                        ) { it }
                        Log.i(TAG, "✅ CREATE_SESSION sessionId=${created.id}")
                    }
                    "com.mine.mio.DEBUG_CANCEL" -> {
                        val sessionId = intent.getStringExtra("sessionId") ?: ""
                        if (sessionId.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId"); return@launch }
                        val cancelled = GlobalContext.get().get<MioApi>().agent.commands.cancelSession(sessionId)
                        Log.i(TAG, if (cancelled) "✅ CANCEL sessionId=$sessionId" else "ℹ️ 没有在飞 run")
                    }
                    "com.mine.mio.DEBUG_LIST_ASSISTANTS" -> {
                        val assistants = GlobalContext.get().get<MioApi>().chat.assistants.assistantsNow()
                        assistants.forEach { a -> Log.i(TAG, "👤 助手 id=${a.id} name=${a.name}") }
                    }
                    "com.mine.mio.DEBUG_GET_TIMELINE" -> {
                        val sessionId = intent.getStringExtra("sessionId") ?: ""
                        if (sessionId.isBlank()) { Log.e(TAG, "❌ 缺少 sessionId"); return@launch }
                        val messages = GlobalContext.get().get<MioApi>().chat.messages.getTimeline(sessionId).messages
                        messages.takeLast(5).forEach { m ->
                            val text = m.parts.filterIsInstance<ChatMessagePart.Text>().joinToString("") { it.content }.take(60)
                            Log.i(TAG, "  ${m.role} id=${m.id.take(8)}: $text")
                        }
                    }
                    else -> Log.w(TAG, "⚠️ 未知 action: $action")
                }
            } catch (e: Exception) {
                Log.e(TAG, "❌ ${e.message}", e)
            } finally {
                delivery.finish()
            }
        }
    }

    private fun runRustSmoke(context: Context) {
        val t0 = System.currentTimeMillis()
        val proto = MioRustNative.protocolVersion()
        Log.i(TAG, "🦀 RUST_SMOKE libmio_ffi.so loaded! protocolVersion=$proto")
        val smokeDir = File(context.cacheDir, "rust_smoke_${System.currentTimeMillis()}")
        val bridge = runCatching { GlobalContext.get().get<AndroidRustHostBridge>() }
            .getOrElse { AndroidRustHostBridge(containerCapsProvider = { listOf("linux_container.proot") }) }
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
            deleteTreeNoFollow(smokeDir)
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
}
