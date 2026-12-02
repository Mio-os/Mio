package com.mine.mio.core.plugin

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// 插件沙箱异常：可读中文失败态（超内存/超时/脚本错误/桥失败/环境不支持的统一出口）。
class PluginSandboxException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

// 白名单桥：宿主能力的唯一暴露面——JS 只能按权限列表经异步 RPC 调用注册过的桥函数，返回值只收字符串或 null。
// suspend 契约使宿主异步调用直接继承 RPC 协程取消链，避免 runBlocking 脱离取消域。
fun interface PluginBridge {
    suspend fun call(arguments: List<String>): String?
}

// 常驻沙箱池复用键：同一插件在脚本与权限桥指纹不变时复用常驻 V8 Isolate / Node Worker，
// 升级/改配置/停用/卸载时经 evict(pluginId) 即时销毁旧实例，绝不跨插件共享沙箱。
data class PluginSandboxKey(
    val pluginId: String,
    val scriptFingerprint: String,
    val bridgesFingerprint: String,
)

// 插件 JS 执行引擎抽象：Android 生产环境由 core:plugin-android 的 AndroidJsSandboxEngine（Jetpack JavaScriptEngine / 跨进程 V8）实现，
// 桌面 / 服务器 JVM 环境由本模块的 NodeJsSandboxEngine（跨进程 Node.js V8）实现。
interface PluginJsEngine : AutoCloseable {

    // 在隔离沙箱中加载 preamble + script，并执行目标表达式（支持同步或 async/Promise 返回值）。
    // 返回 null 表示 JS 返回 undefined/null；其余值统一转字符串。
    suspend fun execute(
        script: String,
        scriptName: String = "plugin.js",
        bridges: Map<String, PluginBridge> = emptyMap(),
        preamble: String? = null,
        entryExpression: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String?

    // 常驻池化执行（P1-4）：复用同插件常驻沙箱免重复冷启编译；不支持池化的实现自动回退 execute。
    suspend fun executePooled(
        key: PluginSandboxKey,
        script: String,
        scriptName: String = "plugin.js",
        bridges: Map<String, PluginBridge> = emptyMap(),
        preamble: String? = null,
        entryExpression: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String? = execute(script, scriptName, bridges, preamble, entryExpression, timeoutMs)

    // 逐出指定插件的全部常驻沙箱槽位（停用 / 升级 / 卸载 / 改配置时调用）。
    fun evict(pluginId: String) = Unit

    // 安装门预检：在无桥隔离沙箱内验证 main.js 语法正确且所有声明的工具/钩子均为函数。
    suspend fun precheck(
        script: String,
        pluginId: String,
        requiredFunctions: List<Pair<String, Boolean>>,
    )

    override fun close() = Unit

    companion object {
        const val DEFAULT_TIMEOUT_MS = 10_000L
        const val TOOL_TIMEOUT_MS = 65_000L
        const val POLL_TIMEOUT_MS = 65_000L
        const val HOOK_TIMEOUT_MS = 35_000L
        const val ORCHESTRATION_HOOK_TIMEOUT_MS = 60_000L
        const val MAX_HOOK_TIMEOUT_MS = 120_000L
        const val MEDIA_OUTPUT_TIMEOUT_MS = 300_000L

        // 将任意 Kotlin 字符串编码为安全 JS 字符串字面量（含转义 U+2028/U+2029 行分隔符）。
        fun jsStringLiteral(value: String): String = buildString(value.length + 16) {
            append('"')
            value.forEach { ch ->
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\u2028' -> append("\\u2028")
                    '\u2029' -> append("\\u2029")
                    else -> if (ch.code < 0x20) {
                        append("\\u%04x".format(ch.code))
                    } else {
                        append(ch)
                    }
                }
            }
            append('"')
        }
    }
}

// 轻量静态预检（供无 JS 引擎的纯静态测试；生产环境一律走真实 V8 干跑）。
object PluginStaticScriptChecker {
    fun precheck(script: String, requiredFunctions: List<Pair<String, Boolean>>) {
        if (script.isBlank()) throw PluginException("main.js 不能为空")
        requiredFunctions.distinctBy { it.first }.forEach { (fnName, isTool) ->
            val escaped = Regex.escape(fnName)
            val pattern = Regex(
                """(?:^|[\s;])(?:async\s+)?function\s+$escaped\s*\(|(?:^|[\s;])(?:var|let|const)\s+$escaped\s*=|(?:globalThis|this)\.$escaped\s*=""",
            )
            if (!pattern.containsMatchIn(script)) {
                val label = if (isTool) "工具函数" else "运行钩子函数"
                throw PluginException("main.js 缺少$label $fnName（JS 契约：须定义同名函数）")
            }
        }
    }
}

// V8 Isolate / Node.js 异步双向 RPC 协议编解码、脚本装配与公共预检（供 core:plugin 与 core:plugin-android 共用）。
object PluginJsRpc {
    const val BRIDGE_PORT_NAME = "mio_bridge"
    const val NULL_SENTINEL = "__MIO_JS_NULL__"
    private const val PRECHECK_TIMEOUT_MS = 10_000L

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    data class Request(val id: Int, val name: String, val args: List<String> = emptyList())

    @Serializable
    data class Response(val id: Int, val ok: Boolean, val value: String? = null, val error: String? = null)

    suspend fun handle(raw: String, bridges: Map<String, PluginBridge>): String {
        val req = try {
            json.decodeFromString(Request.serializer(), raw)
        } catch (e: Throwable) {
            return json.encodeToString(Response.serializer(), Response(id = -1, ok = false, error = "非法桥请求：${e.message}"))
        }
        val bridge = bridges[req.name]
            ?: return json.encodeToString(Response.serializer(), Response(id = req.id, ok = false, error = "未授权或未注册的宿主桥：${req.name}"))
        return try {
            json.encodeToString(Response.serializer(), Response(id = req.id, ok = true, value = bridge.call(req.args)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            json.encodeToString(Response.serializer(), Response(id = req.id, ok = false, error = e.message ?: e.javaClass.simpleName))
        }
    }

    suspend fun precheckWith(
        engine: PluginJsEngine,
        script: String,
        pluginId: String,
        requiredFunctions: List<Pair<String, Boolean>>,
        timeoutMs: Long = PRECHECK_TIMEOUT_MS,
    ) {
        if (script.isBlank()) throw PluginException("main.js 不能为空")
        val checks = requiredFunctions.map { it.first }.distinct()
            .joinToString(",") { fn -> """[${PluginJsEngine.jsStringLiteral(fn)}, typeof $fn]""" }
        val probe = """(() => JSON.stringify([$checks].filter((p) => p[1] !== "function").map((p) => p[0])))()"""
        val missingJson = try {
            engine.execute(
                script = script,
                scriptName = "$pluginId/precheck.js",
                bridges = emptyMap(),
                preamble = PluginBridges.MIO_BRIDGE_PREAMBLE,
                entryExpression = probe,
                timeoutMs = timeoutMs,
            ) ?: "[]"
        } catch (e: PluginSandboxException) {
            throw PluginException("main.js 预检失败：${e.message}")
        }
        val missing = runSuspendCatching {
            json.decodeFromString(ListSerializer(String.serializer()), missingJson)
        }.getOrDefault(emptyList())
        if (missing.isNotEmpty()) {
            val first = missing.first()
            val isTool = requiredFunctions.firstOrNull { it.first == first }?.second == true
            val label = if (isTool) "工具函数" else "运行钩子函数"
            throw PluginException("main.js 缺少$label $first（JS 契约：须定义同名函数）")
        }
    }

    fun buildEvaluationScript(
        allowedBridges: Set<String>,
        preamble: String?,
        userScript: String,
        entryExpression: String,
    ): String = buildInitScript(allowedBridges, preamble, userScript) + "\n" + buildPooledEntryScript(entryExpression)

    // 常驻 Isolate 首载脚本：仅执行一次 RPC 引导、preamble 与插件主脚本，不运行具体入口调用。
    fun buildInitScript(
        allowedBridges: Set<String>,
        preamble: String?,
        userScript: String,
    ): String {
        val allowedArray = allowedBridges.joinToString(",") { PluginJsEngine.jsStringLiteral(it) }
        return buildString {
            append(ASYNC_RPC_BOOTSTRAP.replace("__ALLOWED_BRIDGES__", allowedArray))
            append('\n')
            if (!preamble.isNullOrBlank()) {
                append(preamble)
                append('\n')
            }
            append(userScript)
        }
    }

    // 常驻 Isolate 单次入口表达式包装。
    fun buildPooledEntryScript(entryExpression: String): String =
        """
        (async () => {
          const __mio_out = await ($entryExpression);
          return (__mio_out === undefined || __mio_out === null) ? "$NULL_SENTINEL" : String(__mio_out);
        })();
        """.trimIndent()

    private const val ASYNC_RPC_BOOTSTRAP = """
        const __mio_allowed = new Set([__ALLOWED_BRIDGES__]);
        function __mio_has(name) { return __mio_allowed.has(name); }
        let __mio_port_promise = null;
        let __mio_req_seq = 1;
        const __mio_pending = new Map();
        async function __mio_get_port() {
          if (!__mio_port_promise) {
            __mio_port_promise = Promise.resolve(android.getNamedPort("$BRIDGE_PORT_NAME")).then((port) => {
              port.onmessage = (ev) => {
                const raw = typeof ev === "string" ? ev : (ev && ev.data !== undefined ? ev.data : "");
                let resp;
                try { resp = JSON.parse(String(raw)); } catch (_) { return; }
                const item = __mio_pending.get(resp.id);
                if (!item) return;
                __mio_pending.delete(resp.id);
                if (resp.ok) item.resolve(resp.value === undefined ? null : resp.value);
                else item.reject(new Error(resp.error || "宿主桥调用失败"));
              };
              return port;
            });
          }
          return __mio_port_promise;
        }
        async function __mio_call(name, args) {
          if (!__mio_allowed.has(name)) throw new Error("未授权的宿主桥：" + name);
          const port = await __mio_get_port();
          const id = __mio_req_seq++;
          const list = Array.isArray(args) ? args.map((v) => (v === undefined || v === null) ? "" : String(v)) : [];
          return await new Promise((resolve, reject) => {
            __mio_pending.set(id, { resolve, reject });
            port.postMessage(JSON.stringify({ id, name, args: list }));
          });
        }
    """
}
