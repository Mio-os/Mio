package com.mine.mio.core.plugin

import com.mine.mio.core.domain.harness.HarnessEventBus
import com.mine.mio.core.domain.harness.HarnessScopeMatch
import com.mine.mio.core.domain.tool.PluginCustomEventPayload
import com.mine.mio.core.domain.tool.PluginPermission
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// 公共桥参数解码辅助：消灭各桥文件重复手写的 requireArg / decodeOrDefault / decodeRequired。
internal object PluginBridgeCodec {
    val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun requireArg(args: List<String>, index: Int, apiName: String, param: String): String =
        args.getOrNull(index).orEmpty().trim().ifBlank { throw PluginException("$apiName 缺少参数 $param") }

    inline fun <reified T> decodeOrDefault(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank() || raw == "undefined" || raw == "null") return fallback
        return try {
            json.decodeFromString(raw)
        } catch (e: Throwable) {
            throw PluginException("参数 JSON 格式非法：${e.message ?: "格式错误"}")
        }
    }

    inline fun <reified T> decodeRequired(raw: String?, apiName: String): T {
        if (raw.isNullOrBlank() || raw == "undefined" || raw == "null") {
            throw PluginException("$apiName 缺少必填对象参数")
        }
        return try {
            json.decodeFromString(raw)
        } catch (e: Throwable) {
            throw PluginException("$apiName 参数格式非法：${e.message ?: "JSON 错误"}")
        }
    }
}

// 插件宿主桥入参编解码约定：声明一次即可同时生成 Kotlin 桥表与 JS 侧异步代理。
enum class PluginBridgeArgMode {
    // JS 无参调用 → []
    NONE,
    // JS 接收单个参数对象 → JSON.stringify(arg || {})
    JSON_OBJECT,
    // JS 接收单个数组参数 → JSON.stringify(arg || [])
    JSON_ARRAY,
    // JS 接收 (a, b, c) → 按字符串数组透传给 args
    STRING_ARGS,
    // JS 接收 (id, obj) → [String(id ?? ""), JSON.stringify(obj || {})]
    ID_AND_JSON,
    // JS 接收 (event, payload, scope) → [String(event), JSON.stringify(payload), JSON.stringify(scope)]
    EVENT_EMIT,
}

// 插件宿主桥返回值解码约定。
enum class PluginBridgeReturnMode {
    JSON,
    BOOLEAN,
    NUMBER,
    RAW,
}

// 声明式桥方法描述符：单源定义命名空间、方法名、底层桥名、权限门控与实现。
data class PluginBridgeMethod(
    val method: String,
    val bridgeName: String,
    val permission: String? = null,
    val argMode: PluginBridgeArgMode = PluginBridgeArgMode.JSON_OBJECT,
    val returnMode: PluginBridgeReturnMode = PluginBridgeReturnMode.JSON,
    val anyOfPermissions: Set<String> = emptySet(),
    val parseJsonResult: Boolean = true,
    val customJs: ((bridgeName: String) -> String)? = null,
    val registerBridge: Boolean = true,
    val handler: PluginBridge = PluginBridge { "" },
) {
    fun isPermitted(permissions: Set<String>): Boolean = when {
        permission != null -> matchesPermission(permissions, permission)
        anyOfPermissions.isNotEmpty() -> anyOfPermissions.any { matchesPermission(permissions, it) }
        else -> true
    }

    private fun matchesPermission(granted: Set<String>, required: String): Boolean {
        if (required in granted) return true
        val prefix = "$required:"
        return granted.any { it.startsWith(prefix) }
    }

    internal fun effectiveReturnMode(): PluginBridgeReturnMode =
        if (!parseJsonResult && returnMode == PluginBridgeReturnMode.JSON) PluginBridgeReturnMode.RAW else returnMode
}

// 声明式桥命名空间分组：自动生成按权限门控的 Kotlin 桥表与标准 ES2023 异步 JS 代理代码。
data class PluginBridgeGroup(
    val namespace: String,
    val methods: List<PluginBridgeMethod>,
) {
    fun toBridges(permissions: Collection<String>): Map<String, PluginBridge> {
        val permSet = permissions.toSet()
        return buildMap {
            for (m in methods) {
                if (m.registerBridge && m.isPermitted(permSet)) {
                    put(m.bridgeName, m.handler)
                }
            }
        }
    }

    fun generateJsPreamble(): String = buildString {
        for (m in methods) {
            val fnExpr = m.customJs?.invoke(m.bridgeName) ?: defaultJsFunction(m)
            appendLine("if (__mio_has(\"${m.bridgeName}\")) {")
            appendLine("  mio.$namespace = mio.$namespace || {};")
            appendLine("  mio.$namespace.${m.method} = $fnExpr;")
            appendLine("}")
        }
    }.trimEnd()

    private fun defaultJsFunction(m: PluginBridgeMethod): String {
        val callExpr = when (m.argMode) {
            PluginBridgeArgMode.NONE ->
                "__mio_call(\"${m.bridgeName}\", [])"
            PluginBridgeArgMode.JSON_OBJECT ->
                "__mio_call(\"${m.bridgeName}\", [JSON.stringify(arg || {})])"
            PluginBridgeArgMode.JSON_ARRAY ->
                "__mio_call(\"${m.bridgeName}\", [JSON.stringify(arg || [])])"
            PluginBridgeArgMode.STRING_ARGS ->
                "__mio_call(\"${m.bridgeName}\", args.map((v) => v === undefined || v === null ? \"\" : String(v)))"
            PluginBridgeArgMode.ID_AND_JSON ->
                "__mio_call(\"${m.bridgeName}\", [String(id ?? \"\"), JSON.stringify(obj || {})])"
            PluginBridgeArgMode.EVENT_EMIT ->
                "__mio_call(\"${m.bridgeName}\", [String(eventName ?? \"\"), JSON.stringify(payload === undefined ? null : payload), JSON.stringify(scope || {})])"
        }
        val fnSig = when (m.argMode) {
            PluginBridgeArgMode.NONE -> "async ()"
            PluginBridgeArgMode.JSON_OBJECT, PluginBridgeArgMode.JSON_ARRAY -> "async (arg)"
            PluginBridgeArgMode.STRING_ARGS -> "async (...args)"
            PluginBridgeArgMode.ID_AND_JSON -> "async (id, obj)"
            PluginBridgeArgMode.EVENT_EMIT -> "async (eventName, payload, scope)"
        }
        val body = when (m.effectiveReturnMode()) {
            PluginBridgeReturnMode.JSON ->
                "const __raw = await $callExpr; return (__raw === undefined || __raw === null || __raw === \"\") ? null : JSON.parse(__raw);"
            PluginBridgeReturnMode.BOOLEAN ->
                "return (await $callExpr) === \"true\";"
            PluginBridgeReturnMode.NUMBER ->
                "return Number(await $callExpr);"
            PluginBridgeReturnMode.RAW ->
                "return await $callExpr;"
        }
        return "$fnSig => { $body }"
    }
}

internal fun List<PluginBridgeGroup>.toBridges(permissions: Collection<String>): Map<String, PluginBridge> = buildMap {
    for (group in this@toBridges) putAll(group.toBridges(permissions))
}

internal fun List<PluginBridgeGroup>.generateJsPreamble(): String =
    joinToString("\n") { it.generateJsPreamble() }

// 自定义信号灯发射嵌套深度护栏：防插件 A→B→A 无限递归广播。
private class CustomEventEmitDepth(val depth: Int) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<CustomEventEmitDepth>
}

// 开放事件总线桥（基于 PluginBridgeGroup 单源声明）：让 JS 插件（后台 runtime 或同步 hooks）与 Kotlin 内置插件共用同一条 HarnessEventBus。
internal object PluginEventBridges {
    private val json = Json { ignoreUnknownKeys = true }
    private const val MAX_CUSTOM_EVENT_DEPTH = 4

    private fun groupFor(pluginId: String, bus: HarnessEventBus?): PluginBridgeGroup = PluginBridgeGroup(
        namespace = "events",
        methods = listOf(
            PluginBridgeMethod(
                method = "emit",
                bridgeName = "__mio_events_emit",
                anyOfPermissions = setOf(PluginPermission.RUNTIME.key, PluginPermission.AGENT_HOOKS.key),
                argMode = PluginBridgeArgMode.EVENT_EMIT,
                returnMode = PluginBridgeReturnMode.RAW,
                handler = PluginBridge { args ->
                    val eventName = args.getOrNull(0)?.trim().orEmpty()
                    if (!PluginHookEvents.isCustomEvent(eventName)) {
                        throw PluginException("自定义事件名须以 custom. 开头（如 custom.ping）：$eventName")
                    }
                    val depth = coroutineContext[CustomEventEmitDepth]?.depth ?: 0
                    if (depth >= MAX_CUSTOM_EVENT_DEPTH) {
                        throw PluginException("自定义事件嵌套广播超过上限（$MAX_CUSTOM_EVENT_DEPTH），已中止：$eventName")
                    }
                    val targetBus = bus ?: return@PluginBridge "noop"
                    val payloadRaw = args.getOrNull(1).orEmpty()
                    val scopeRaw = args.getOrNull(2).orEmpty()
                    val scopeObj = runCatching {
                        if (scopeRaw.isBlank()) null else json.parseToJsonElement(scopeRaw) as? JsonObject
                    }.getOrNull()
                    val match = HarnessScopeMatch(
                        sessionId = (scopeObj?.get("sessionId") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() },
                        assistantId = (scopeObj?.get("assistantId") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() },
                        runId = (scopeObj?.get("runId") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() },
                    )
                    withContext(CustomEventEmitDepth(depth + 1)) {
                        targetBus.emitRaw(
                            eventName = eventName,
                            payload = PluginCustomEventPayload(
                                sourcePluginId = pluginId,
                                rawJson = payloadRaw.ifBlank { "null" },
                            ),
                            match = match,
                        )
                    }
                    "ok"
                },
            ),
        ),
    )

    fun forPlugin(manifest: PluginManifest, bus: HarnessEventBus?): Map<String, PluginBridge> =
        if (bus == null) emptyMap() else groupFor(manifest.id, bus).toBridges(manifest.permissions)

    val MIO_EVENTS_PREAMBLE: String = groupFor("", null).generateJsPreamble()
}
