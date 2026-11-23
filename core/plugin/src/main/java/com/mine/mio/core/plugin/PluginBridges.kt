package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginPermission
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URI

@Serializable
data class PluginHttpRequest(
    val url: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val timeoutMs: Int = PluginBridges.DEFAULT_TIMEOUT_MS,
)

@Serializable
data class PluginHttpResponse(
    val status: Int,
    val ok: Boolean,
    val headers: Map<String, String> = emptyMap(),
    val body: String = "",
)

// 插件 HTTP 执行口：core:plugin 内置轻量默认实现（纯 JVM 可单测），app 装配面可注入共享 OkHttpClient 支持取消。
fun interface PluginHttpClient {
    fun execute(request: PluginHttpRequest): PluginHttpResponse
}

// 桥面：宿主能力按 manifest.permissions 严格门控注册——未声明权限对应命名空间一律 undefined；
// mio.config / mio.kv / mio.log 仅访问插件自有沙箱空间，默认随插件实例注册。
object PluginBridges {
    val PERMISSION_HTTP: String = PluginPermission.HTTP.key
    const val MAX_BODY_BYTES = 1_000_000
    const val DEFAULT_TIMEOUT_MS = 15_000
    const val MIN_TIMEOUT_MS = 1_000
    const val MAX_TIMEOUT_MS = 60_000

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mapSerializer = MapSerializer(String.serializer(), String.serializer())
    private val listSerializer = ListSerializer(String.serializer())
    private val allowedMethods = setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")

    val defaultHttpClient: PluginHttpClient = PluginHttpClient { req -> executeWithUrlConnection(req) }

    // 仅按权限集构建 HTTP 桥表（供独立沙箱单测使用）。
    fun forPermissions(
        permissions: Collection<String>,
        httpClient: PluginHttpClient = defaultHttpClient,
    ): Map<String, PluginBridge> = buildMap {
        if (PERMISSION_HTTP in permissions) {
            putHttpBridges(this, httpClient)
        }
    }

    // 完整插件桥表：私有 config + kv（始终可用）+ HTTP/WS（按权限）+ 宿主领域 API（按权限）。
    fun forPlugin(
        manifest: PluginManifest,
        storage: PluginStorage,
        httpClient: PluginHttpClient = defaultHttpClient,
        hostApi: PluginHostApi? = null,
        webSocketHub: PluginWebSocketHub? = null,
    ): Map<String, PluginBridge> = buildMap {
        put("__mio_config_get", PluginBridge { args ->
            val key = args.getOrNull(0).orEmpty()
            storage.resolvedConfig(manifest)[key] ?: ""
        })
        put("__mio_config_all", PluginBridge {
            json.encodeToString(mapSerializer, storage.resolvedConfig(manifest))
        })
        put("__mio_kv_get", PluginBridge { args ->
            storage.kvGet(manifest.id, args.getOrNull(0).orEmpty())
        })
        put("__mio_kv_set", PluginBridge { args ->
            storage.kvSet(manifest.id, args.getOrNull(0).orEmpty(), args.getOrNull(1).orEmpty())
            "ok"
        })
        put("__mio_kv_remove", PluginBridge { args ->
            storage.kvRemove(manifest.id, args.getOrNull(0).orEmpty())
            "ok"
        })
        put("__mio_kv_keys", PluginBridge {
            json.encodeToString(listSerializer, storage.kvKeys(manifest.id))
        })
        if (PERMISSION_HTTP in manifest.permissions) {
            putHttpBridges(this, httpClient)
        }
        putAll(PluginWebSocketBridges.forPlugin(manifest, webSocketHub))
        putAll(PluginHostBridges.forPlugin(manifest, hostApi))
    }

    private fun putHttpBridges(map: MutableMap<String, PluginBridge>, httpClient: PluginHttpClient) {
        map["__mio_http_request"] = PluginBridge { args ->
            val raw = args.getOrNull(0).orEmpty()
            val req = parseHttpRequest(raw)
            val resp = executeChecked(req, httpClient)
            json.encodeToString(PluginHttpResponse.serializer(), resp)
        }
        map["mc_http_get"] = PluginBridge { args ->
            val url = requireUrl(args, 0, "mc_http_get")
            executeChecked(PluginHttpRequest(url = url, method = "GET"), httpClient).body
        }
        map["mc_http_post"] = PluginBridge { args ->
            val url = requireUrl(args, 0, "mc_http_post")
            val body = args.getOrElse(1) { "" }
            val req = PluginHttpRequest(
                url = url,
                method = "POST",
                headers = mapOf("Content-Type" to "application/json"),
                body = body,
            )
            executeChecked(req, httpClient).body
        }
    }

    fun parseHttpRequest(rawJson: String): PluginHttpRequest {
        if (rawJson.isBlank()) throw PluginException("mio.http.request 缺少请求参数")
        val req = try {
            json.decodeFromString(PluginHttpRequest.serializer(), rawJson)
        } catch (e: Throwable) {
            throw PluginException("mio.http.request 参数格式非法：${e.message ?: "JSON 错误"}")
        }
        if (req.url.isBlank()) throw PluginException("mio.http.request 缺少 url")
        val method = req.method.trim().uppercase().ifEmpty { "GET" }
        if (method !in allowedMethods) throw PluginException("不支持的 HTTP 方法：$method")
        return req.copy(
            method = method,
            timeoutMs = req.timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS),
        )
    }

    fun validateHttpUrl(url: String): URI {
        val uri = try {
            URI(url)
        } catch (e: Throwable) {
            throw PluginException("URL 非法：$url")
        }
        if (uri.scheme != "http" && uri.scheme != "https") {
            throw PluginException("桥只允许 http/https，拒绝：${uri.scheme ?: "无协议"}")
        }
        return uri
    }

    fun truncateBody(text: String): String =
        if (text.length > MAX_BODY_BYTES) {
            text.take(MAX_BODY_BYTES) + "\n（超 ${MAX_BODY_BYTES / 1000}K 字符已截断）"
        } else {
            text
        }

    fun httpGet(url: String): String =
        executeChecked(PluginHttpRequest(url = url, method = "GET"), defaultHttpClient).body

    fun httpPost(url: String, body: String): String =
        executeChecked(
            PluginHttpRequest(
                url = url,
                method = "POST",
                headers = mapOf("Content-Type" to "application/json"),
                body = body,
            ),
            defaultHttpClient,
        ).body

    private fun executeChecked(request: PluginHttpRequest, httpClient: PluginHttpClient): PluginHttpResponse {
        validateHttpUrl(request.url)
        val clamped = request.copy(timeoutMs = request.timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS))
        val resp = try {
            httpClient.execute(clamped)
        } catch (e: PluginException) {
            throw e
        } catch (e: Throwable) {
            throw PluginException("网络请求失败：${e.message ?: e.javaClass.simpleName}")
        }
        return resp.copy(body = truncateBody(resp.body))
    }

    private fun requireUrl(args: List<String>, index: Int, bridge: String): String {
        val url = args.getOrNull(index).orEmpty()
        if (url.isBlank()) throw PluginException("桥 $bridge 缺少 url 参数")
        return url
    }

    private fun executeWithUrlConnection(request: PluginHttpRequest): PluginHttpResponse {
        val uri = validateHttpUrl(request.url)
        val conn = (uri.toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = request.method
            connectTimeout = request.timeoutMs
            readTimeout = request.timeoutMs
            request.headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (request.body != null && request.method != "GET" && request.method != "HEAD") {
                doOutput = true
                if (request.headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                    setRequestProperty("Content-Type", "application/json")
                }
            }
        }
        try {
            if (request.body != null && request.method != "GET" && request.method != "HEAD") {
                conn.outputStream.use { os -> os.write(request.body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { String(it.readBytes(), Charsets.UTF_8) } ?: "HTTP $code（无响应体）"
            val respHeaders = buildMap {
                conn.headerFields?.forEach { (k, vals) ->
                    if (!k.isNullOrBlank() && !vals.isNullOrEmpty()) put(k, vals.joinToString(", "))
                }
            }
            return PluginHttpResponse(
                status = code,
                ok = code in 200..299,
                headers = respHeaders,
                body = truncateBody(text),
            )
        } finally {
            conn.disconnect()
        }
    }

    // 注入进 JS 沙箱的 ES5 命名空间包装：将原始字符串桥组装为标准 mio.* 对象。
    val MIO_BRIDGE_PREAMBLE: String = """
        var mio = {
          config: {
            get: function(key) {
              return typeof __mio_config_get === "function" ? __mio_config_get(String(key || "")) : "";
            },
            all: function() {
              return typeof __mio_config_all === "function" ? JSON.parse(__mio_config_all()) : {};
            }
          },
          kv: {
            get: function(key) {
              if (typeof __mio_kv_get !== "function") return null;
              var v = __mio_kv_get(String(key || ""));
              return v === undefined ? null : v;
            },
            set: function(key, value) {
              if (typeof __mio_kv_set === "function") __mio_kv_set(String(key || ""), String(value));
            },
            remove: function(key) {
              if (typeof __mio_kv_remove === "function") __mio_kv_remove(String(key || ""));
            },
            keys: function() {
              return typeof __mio_kv_keys === "function" ? JSON.parse(__mio_kv_keys()) : [];
            },
            getJson: function(key, fallback) {
              var raw = mio.kv.get(key);
              if (raw === null || raw === "") return fallback === undefined ? null : fallback;
              try { return JSON.parse(raw); } catch (e) { return fallback === undefined ? null : fallback; }
            },
            setJson: function(key, value) {
              mio.kv.set(key, JSON.stringify(value === undefined ? null : value));
            }
          }
        };
        if (typeof __mio_http_request === "function") {
          mio.http = {
            request: function(opts) {
              return JSON.parse(__mio_http_request(JSON.stringify(opts || {})));
            },
            get: function(url, headers) {
              return JSON.parse(__mio_http_request(JSON.stringify({ method: "GET", url: url, headers: headers || {} })));
            },
            post: function(url, body, headers) {
              var payload = typeof body === "string" ? body : JSON.stringify(body === undefined ? {} : body);
              return JSON.parse(__mio_http_request(JSON.stringify({ method: "POST", url: url, body: payload, headers: headers || {} })));
            }
          };
        }
    """.trimIndent() + "\n" + PluginWebSocketBridges.MIO_WS_PREAMBLE + "\n" + PluginHostBridges.MIO_HOST_PREAMBLE + "\n" + PluginExtendedBridges.MIO_EXTENDED_PREAMBLE + "\n" + PluginMediaBridges.MIO_MEDIA_PREAMBLE + "\n" + PluginVoiceBridges.MIO_VOICE_PREAMBLE + "\n" + PluginWorkspaceBridges.MIO_WORKSPACE_PREAMBLE + "\n" + PluginConfigBridges.MIO_CONFIG_PREAMBLE + "\n" + PluginSystemBridges.MIO_SYSTEM_PREAMBLE
}
