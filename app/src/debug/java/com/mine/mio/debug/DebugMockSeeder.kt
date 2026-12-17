package com.mine.mio.debug

import android.content.Context
import android.content.Intent
import android.system.Os
import android.util.Log
import com.mine.mio.platform.rustcore.RustEmbeddedRuntime
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject
import org.koin.core.context.GlobalContext

/**
 * Debug 专用的 0.5 秒快速种子注入器 & 内循环工具直调桥（零侵入 Release 构建）：
 * 1. 默认注入 Mock OpenAI，也可通过 `provider_name`/`api_key`/`model_id` 注入真实 OpenAI 兼容 LLM（用于自循环）；
 * 2. 开启进程内 `MIO_ENABLE_TOOL_HARNESS=1` 并输出本机端口与 Token，供 PC 经 `adb forward` 直连安卓真核执行内循环工具压测。
 */
internal object DebugMockSeeder {
    private const val TAG = KernelDebugReceiver.TAG

    fun logHarnessInfo() {
        runCatching { Os.setenv("MIO_ENABLE_TOOL_HARNESS", "1", true) }
            .onFailure { Log.w(TAG, "setenv MIO_ENABLE_TOOL_HARNESS failed: ${it.message}") }
        val runtime = GlobalContext.getOrNull()?.getOrNull<RustEmbeddedRuntime>()
        val info = runtime?.currentInfo
        if (info == null || !info.ok || info.baseUrl.isBlank() || info.token.isBlank()) {
            Log.e(TAG, "❌ HARNESS_INFO 失败：嵌入式 Rust 核尚未就绪 (info=$info)")
            return
        }
        val port = runCatching { URI(info.baseUrl).port }.getOrDefault(-1)
        Log.i(TAG, "✅ HARNESS_INFO port=$port token=${info.token} baseUrl=${info.baseUrl}")
    }

    fun seed(context: Context, intent: Intent) {
        runCatching { Os.setenv("MIO_ENABLE_TOOL_HARNESS", "1", true) }
            .onFailure { Log.w(TAG, "setenv MIO_ENABLE_TOOL_HARNESS failed: ${it.message}") }
        val mockUrl = intent.getStringExtra("mock_url")?.trim()?.trimEnd('/').orEmpty()
        if (mockUrl.isBlank()) {
            Log.e(TAG, "❌ SEED_MOCK 缺少 mock_url 参数")
            return
        }
        val providerName = intent.getStringExtra("provider_name")?.trim().orEmpty().ifBlank { "MockOpenAI" }
        val apiKey = intent.getStringExtra("api_key")?.trim().orEmpty().ifBlank { "sk-mio-mock-test" }
        val chatWireId = intent.getStringExtra("model_id")?.trim().orEmpty().ifBlank { "mio-mock-chat" }
        val rawGroups = intent.getStringExtra("tool_groups").orEmpty()
        val groups = rawGroups.split(',').map { it.trim() }.filter { it.isNotEmpty() }

        val runtime = GlobalContext.getOrNull()?.getOrNull<RustEmbeddedRuntime>()
        val info = runtime?.currentInfo
        if (info == null || !info.ok || info.baseUrl.isBlank() || info.token.isBlank()) {
            Log.e(TAG, "❌ SEED_MOCK 失败：嵌入式 Rust 核尚未就绪 (info=$info)")
            return
        }
        val base = info.baseUrl.trimEnd('/')
        val token = info.token
        val port = runCatching { URI(info.baseUrl).port }.getOrDefault(-1)
        val wsDir = File(context.filesDir, "qa_workspace").apply { mkdirs() }

        apiCall(
            base,
            token,
            "PUT",
            "/api/v1/providers/p-mock",
            JSONObject()
                .put("id", "p-mock")
                .put("name", providerName)
                .put("type", "OpenAI")
                .put("baseUrl", mockUrl)
                .put("apiKey", apiKey)
                .put("path", "/chat/completions")
                .put("enabled", true)
                .toString(),
        )
        apiCall(
            base,
            token,
            "PUT",
            "/api/v1/models/m-mock-chat",
            JSONObject()
                .put("id", "m-mock-chat")
                .put("wireId", chatWireId)
                .put("name", chatWireId)
                .put("providerId", "p-mock")
                .put("type", "CHAT")
                .put("inputModalities", JSONArray().put("TEXT").put("IMAGE"))
                .put("outputModalities", JSONArray().put("TEXT"))
                .put("contextTokens", 162000)
                .toString(),
        )
        apiCall(
            base,
            token,
            "PUT",
            "/api/v1/models/m-mock-embed",
            JSONObject()
                .put("id", "m-mock-embed")
                .put("wireId", "mio-mock-embed")
                .put("name", "mio-mock-embed")
                .put("providerId", "p-mock")
                .put("type", "EMBEDDING")
                .put("inputModalities", JSONArray().put("TEXT"))
                .put("outputModalities", JSONArray().put("TEXT"))
                .toString(),
        )
        apiCall(
            base,
            token,
            "PUT",
            "/api/v1/models/m-mock-image",
            JSONObject()
                .put("id", "m-mock-image")
                .put("wireId", "mio-mock-image")
                .put("name", "mio-mock-image")
                .put("providerId", "p-mock")
                .put("type", "IMAGE")
                .put("inputModalities", JSONArray().put("TEXT"))
                .put("outputModalities", JSONArray().put("IMAGE"))
                .toString(),
        )

        val wsResp = apiCall(
            base,
            token,
            "POST",
            "/api/v1/workspaces",
            JSONObject().put("name", "QA Sandbox").put("path", wsDir.absolutePath).toString(),
        )
        val wsId = runCatching { JSONObject(wsResp).optString("id", "") }.getOrDefault("")

        val cfgRaw = apiCall(base, token, "GET", "/api/v1/config", null)
        val cfgObj = JSONObject(cfgRaw)
        cfgObj.put("chatModelId", "m-mock-chat")
        cfgObj.put("imageModelId", "m-mock-image")
        if (wsId.isNotBlank()) {
            cfgObj.put("workspaceId", wsId)
            cfgObj.put("workspaceCwd", wsDir.absolutePath)
        }
        val toolsArr = JSONArray()
        groups.forEach { toolsArr.put(it) }
        cfgObj.put("localTools", toolsArr)
        apiCall(base, token, "PUT", "/api/v1/config", cfgObj.toString())

        val newSessReq = JSONObject().put("modelId", "m-mock-chat")
        if (wsId.isNotBlank()) newSessReq.put("workspaceId", wsId)
        val sessResp = apiCall(base, token, "POST", "/api/v1/sessions/new", newSessReq.toString())
        val sid = runCatching { JSONObject(sessResp).optString("id", "") }.getOrDefault("")
        apiCall(
            base,
            token,
            "PUT",
            "/api/v1/selection",
            JSONObject().put("modelId", "m-mock-chat").put("sessionId", sid).toString(),
        )
        Log.i(TAG, "✅ SEED_MOCK ok sid=$sid ws=$wsId port=$port token=$token model=$chatWireId groups=${groups.joinToString(",")}")
    }

    private fun apiCall(base: String, token: String, method: String, path: String, body: String?): String {
        val conn = (URL(base + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                error("SEED_MOCK $method $path HTTP $code: ${text.take(300)}")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }
}
