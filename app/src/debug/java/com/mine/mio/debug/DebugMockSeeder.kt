package com.mine.mio.debug

import android.content.Context
import android.content.Intent
import android.util.Log
import com.mine.mio.platform.rustcore.RustEmbeddedRuntime
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject
import org.koin.core.context.GlobalContext

/**
 * Debug 专用的 0.5 秒快速种子注入器（零侵入 Release 构建）：
 * 直接向同进程嵌入式 Rust 核本地回环 API 写入 Mock OpenAI 提供商、模型、隔离工作区与工具组，
 * 让自动化工具深测跳过 30 步重复配环境点击，把真机交互预算 100% 留给工具执行与用户交互。
 */
internal object DebugMockSeeder {
    private const val TAG = KernelDebugReceiver.TAG

    fun seed(context: Context, intent: Intent) {
        val mockUrl = intent.getStringExtra("mock_url")?.trim()?.trimEnd('/').orEmpty()
        if (mockUrl.isBlank()) {
            Log.e(TAG, "❌ SEED_MOCK 缺少 mock_url 参数")
            return
        }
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
        val wsDir = File(context.filesDir, "qa_workspace").apply { mkdirs() }

        apiCall(
            base,
            token,
            "PUT",
            "/api/v1/providers/p-mock",
            JSONObject()
                .put("id", "p-mock")
                .put("name", "MockOpenAI")
                .put("type", "OpenAI")
                .put("baseUrl", mockUrl)
                .put("apiKey", "sk-mio-mock-test")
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
                .put("wireId", "mio-mock-chat")
                .put("name", "mio-mock-chat")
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
        Log.i(TAG, "✅ SEED_MOCK ok sid=$sid ws=$wsId groups=${groups.joinToString(",")}")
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
