package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginMediaApi
import com.mine.mio.core.domain.tool.PluginPermission
import java.net.URI
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

// 桥面总入口：全部命名空间统一经 PluginBridgeGroup 单源声明，同时产出按权限门控的 Kotlin 桥表与 ES2023 异步 JS 代理。
object PluginBridges {
    val PERMISSION_HTTP: String = PluginPermission.HTTP.key
    const val MAX_BODY_BYTES = PluginHttp.MAX_BODY_BYTES
    const val DEFAULT_TIMEOUT_MS = PluginHttp.DEFAULT_TIMEOUT_MS
    const val MIN_TIMEOUT_MS = PluginHttp.MIN_TIMEOUT_MS
    const val MAX_TIMEOUT_MS = PluginHttp.MAX_TIMEOUT_MS

    private val json = PluginBridgeCodec.json
    private val mapSerializer = MapSerializer(String.serializer(), String.serializer())
    private val listSerializer = ListSerializer(String.serializer())

    val defaultHttpClient: PluginHttpClient get() = PluginHttp.defaultHttpClient

    private fun coreGroups(
        manifest: PluginManifest?,
        storage: PluginStorage?,
        httpClient: PluginHttpClient,
        permissions: Collection<String>,
        media: PluginMediaApi?,
    ): List<PluginBridgeGroup> = listOf(
        PluginBridgeGroup(
            namespace = "config",
            methods = listOf(
                PluginBridgeMethod(
                    method = "get",
                    bridgeName = "__mio_config_get",
                    customJs = { b -> """async (key) => ((await __mio_call("$b", [String(key ?? "")])) ?? "")""" },
                    handler = PluginBridge { args ->
                        val key = args.getOrNull(0).orEmpty()
                        checkNotNull(storage).resolvedConfig(checkNotNull(manifest))[key] ?: ""
                    },
                ),
                PluginBridgeMethod(
                    method = "all",
                    bridgeName = "__mio_config_all",
                    argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge {
                        json.encodeToString(mapSerializer, checkNotNull(storage).resolvedConfig(checkNotNull(manifest)))
                    },
                ),
            ),
        ),
        PluginBridgeGroup(
            namespace = "kv",
            methods = listOf(
                PluginBridgeMethod(
                    method = "get",
                    bridgeName = "__mio_kv_get",
                    customJs = { b -> """async (key) => { const v = await __mio_call("$b", [String(key ?? "")]); return v === undefined ? null : v; }""" },
                    handler = PluginBridge { args ->
                        checkNotNull(storage).kvGet(checkNotNull(manifest).id, args.getOrNull(0).orEmpty())
                    },
                ),
                PluginBridgeMethod(
                    method = "set",
                    bridgeName = "__mio_kv_set",
                    customJs = { b -> """async (key, value) => { await __mio_call("$b", [String(key ?? ""), String(value)]); }""" },
                    handler = PluginBridge { args ->
                        checkNotNull(storage).kvSet(checkNotNull(manifest).id, args.getOrNull(0).orEmpty(), args.getOrNull(1).orEmpty())
                        "ok"
                    },
                ),
                PluginBridgeMethod(
                    method = "remove",
                    bridgeName = "__mio_kv_remove",
                    customJs = { b -> """async (key) => { await __mio_call("$b", [String(key ?? "")]); }""" },
                    handler = PluginBridge { args ->
                        checkNotNull(storage).kvRemove(checkNotNull(manifest).id, args.getOrNull(0).orEmpty())
                        "ok"
                    },
                ),
                PluginBridgeMethod(
                    method = "keys",
                    bridgeName = "__mio_kv_keys",
                    argMode = PluginBridgeArgMode.NONE,
                    handler = PluginBridge {
                        json.encodeToString(listSerializer, checkNotNull(storage).kvKeys(checkNotNull(manifest).id))
                    },
                ),
            ),
        ),
        httpGroup(httpClient, permissions, media),
    )

    private fun httpGroup(
        httpClient: PluginHttpClient,
        permissions: Collection<String>,
        media: PluginMediaApi?,
    ): PluginBridgeGroup = PluginBridgeGroup(
        namespace = "http",
        methods = listOf(
            PluginBridgeMethod(
                method = "request",
                bridgeName = "__mio_http_request",
                permission = PERMISSION_HTTP,
                argMode = PluginBridgeArgMode.JSON_OBJECT,
                handler = PluginBridge { args ->
                    val req = PluginHttp.parseHttpRequest(args.getOrNull(0).orEmpty())
                    val allowedDomains = PluginNetworkGuard.allowedDomainsFor(permissions, PERMISSION_HTTP)
                    val scopedReq = req.copy(allowedDomains = allowedDomains)
                    val resolved = scopedReq.bodyMedia?.let { body ->
                        PluginMediaBridges.requireRead(permissions, body.reference)
                        val api = media ?: throw PluginException("媒体读取不可用")
                        scopedReq.copy(resolvedBody = api.openBody(body.reference, body.offset, body.length))
                    } ?: scopedReq
                    val resp = PluginHttp.executeCheckedAsync(resolved, httpClient)
                    json.encodeToString(PluginHttpResponse.serializer(), resp)
                },
            ),
            PluginBridgeMethod(
                method = "get",
                bridgeName = "__mio_http_request",
                permission = PERMISSION_HTTP,
                registerBridge = false,
                customJs = { b ->
                    """async (url, headers) => JSON.parse(await __mio_call("$b", [JSON.stringify({ method: "GET", url, headers: headers || {} })]))"""
                },
            ),
            PluginBridgeMethod(
                method = "post",
                bridgeName = "__mio_http_request",
                permission = PERMISSION_HTTP,
                registerBridge = false,
                customJs = { b ->
                    """async (url, body, headers) => { const payload = typeof body === "string" ? body : JSON.stringify(body === undefined ? {} : body); return JSON.parse(await __mio_call("$b", [JSON.stringify({ method: "POST", url, body: payload, headers: headers || {} })])); }"""
                },
            ),
        ),
    )

    // 仅按权限集构建 HTTP 桥表（供独立沙箱单测使用）。
    fun forPermissions(
        permissions: Collection<String>,
        httpClient: PluginHttpClient = defaultHttpClient,
    ): Map<String, PluginBridge> = httpGroup(httpClient, permissions, null).toBridges(permissions)

    // 完整插件桥表：私有 config + kv（始终可用）+ HTTP/WS（按权限）+ 宿主领域 API（按权限）+ 开放事件总线。
    fun forPlugin(
        manifest: PluginManifest,
        storage: PluginStorage,
        httpClient: PluginHttpClient = defaultHttpClient,
        hostApi: PluginHostApi? = null,
        webSocketHub: PluginWebSocketHub? = null,
        harnessEvents: com.mine.mio.core.domain.harness.HarnessEventBus? = null,
    ): Map<String, PluginBridge> = buildMap {
        putAll(coreGroups(manifest, storage, httpClient, manifest.permissions, hostApi?.media).toBridges(manifest.permissions))
        putAll(PluginWebSocketBridges.forPlugin(manifest, webSocketHub))
        putAll(PluginHostBridges.forPlugin(manifest, hostApi))
        putAll(PluginEventBridges.forPlugin(manifest, harnessEvents))
    }

    fun parseHttpRequest(rawJson: String): PluginHttpRequest = PluginHttp.parseHttpRequest(rawJson)

    fun validateHttpUrl(url: String): URI = PluginHttp.validateHttpUrl(url)

    fun truncateBody(text: String): String = PluginHttp.truncateBody(text)

    fun httpGet(url: String): String =
        PluginHttp.executeChecked(PluginHttpRequest(url = url, method = "GET"), defaultHttpClient).body

    fun httpPost(url: String, body: String): String =
        PluginHttp.executeChecked(
            PluginHttpRequest(
                url = url,
                method = "POST",
                headers = mapOf("Content-Type" to "application/json"),
                body = body,
            ),
            defaultHttpClient,
        ).body

    // 注入进 V8 沙箱的现代异步 ES2023+ 命名空间包装：全部桥接方法由各 PluginBridgeGroup 单源自动生成。
    private val MIO_BASE_PREAMBLE: String = """
        const mio = {
          config: { get: async () => "", all: async () => ({}) },
          kv: {
            get: async () => null,
            set: async () => {},
            remove: async () => {},
            keys: async () => [],
            getJson: async (key, fallback = null) => {
              const raw = await mio.kv.get(key);
              if (raw === null || raw === "") return fallback;
              try { return JSON.parse(raw); } catch (_) { return fallback; }
            },
            setJson: async (key, value) => {
              await mio.kv.set(key, JSON.stringify(value === undefined ? null : value));
            }
          }
        };
    """.trimIndent()

    val MIO_BRIDGE_PREAMBLE: String = listOf(
        MIO_BASE_PREAMBLE,
        coreGroups(null, null, defaultHttpClient, emptyList(), null).generateJsPreamble(),
        PluginWebSocketBridges.MIO_WS_PREAMBLE,
        PluginHostBridges.MIO_HOST_PREAMBLE,
        PluginExtendedBridges.MIO_EXTENDED_PREAMBLE,
        PluginMediaBridges.MIO_MEDIA_PREAMBLE,
        PluginVoiceBridges.MIO_VOICE_PREAMBLE,
        PluginWorkspaceBridges.MIO_WORKSPACE_PREAMBLE,
        PluginConfigBridges.MIO_CONFIG_PREAMBLE,
        PluginSystemBridges.MIO_SYSTEM_PREAMBLE,
        PluginEventBridges.MIO_EVENTS_PREAMBLE,
    ).joinToString("\n")
}
