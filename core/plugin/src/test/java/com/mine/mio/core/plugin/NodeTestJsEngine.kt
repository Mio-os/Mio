package com.mine.mio.core.plugin

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.Executors

// 桌面 JVM 单测专用 V8 引擎适配器（仅住 test 源集，不进 APK）：
// 使用本机 Node.js V8 进程复刻与 AndroidJsSandboxEngine 完全一致的 __mio_has / __mio_call 异步 RPC 协议，
// 使得全部权限门控桥、工具与 QQ/TG 样例包端到端测试均可在桌面秒跑。
internal class NodeTestJsEngine : PluginJsEngine {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    private data class RpcRequest(val id: Int, val name: String, val args: List<String> = emptyList())

    @Serializable
    private data class RpcResponse(val id: Int, val ok: Boolean, val value: String? = null, val error: String? = null)

    override suspend fun execute(
        script: String,
        scriptName: String,
        bridges: Map<String, PluginBridge>,
        preamble: String?,
        entryExpression: String,
        timeoutMs: Long,
    ): String? {
        val allowedArray = bridges.keys.joinToString(",") { PluginJsEngine.jsStringLiteral(it) }
        val fullCode = buildString {
            append(NODE_RPC_BOOTSTRAP.replace("__ALLOWED_BRIDGES__", allowedArray))
            append('\n')
            if (!preamble.isNullOrBlank()) {
                append(preamble)
                append('\n')
            }
            append(script)
            append('\n')
            append(
                """
                (async () => {
                  try {
                    const out = await ($entryExpression);
                    __mio_emit({ __done: true, ok: true, value: (out === undefined || out === null) ? null : String(out) });
                  } catch (e) {
                    __mio_emit({ __done: true, ok: false, error: (e && e.message) ? String(e.message) : String(e) });
                  }
                })();
                """.trimIndent(),
            )
        }

        val tempScript = java.io.File.createTempFile("mio-plugin-test-", ".cjs")
        tempScript.writeText(fullCode, Charsets.UTF_8)
        val proc = ProcessBuilder("node", tempScript.absolutePath).redirectErrorStream(false).start()
        val pool = Executors.newCachedThreadPool()
        val writeLock = Any()
        try {
            return withTimeout(timeoutMs) {
                runInterruptible(Dispatchers.IO) {
                    val reader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))
                    val writer = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
                    val errText = StringBuilder()
                    val errTask = pool.submit {
                        proc.errorStream.bufferedReader(Charsets.UTF_8).use { errText.append(it.readText()) }
                    }
                    var result: String? = null
                    var finished = false
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.startsWith(DONE_PREFIX)) {
                            val payload = line.removePrefix(DONE_PREFIX)
                            val obj = json.decodeFromString(DoneEnvelope.serializer(), payload)
                            finished = true
                            if (!obj.ok) throw PluginSandboxException("插件脚本执行失败（$scriptName）：${obj.error ?: "JS 异常"}")
                            result = obj.value
                            break
                        }
                        if (line.startsWith(RPC_PREFIX)) {
                            val payload = line.removePrefix(RPC_PREFIX)
                            pool.submit {
                                val resp = handleRpc(payload, bridges)
                                synchronized(writeLock) {
                                    runCatching {
                                        writer.write(resp)
                                        writer.newLine()
                                        writer.flush()
                                    }
                                }
                            }
                        }
                    }
                    proc.waitFor()
                    runCatching { errTask.get() }
                    if (!finished) {
                        val msg = errText.toString().trim().ifEmpty { "Node V8 进程异常退出（exit=${proc.exitValue()}）" }
                        throw PluginSandboxException("插件脚本执行失败（$scriptName）：$msg")
                    }
                    result
                }
            }
        } catch (e: TimeoutCancellationException) {
            proc.destroyForcibly()
            throw PluginSandboxException("插件执行超时（>${timeoutMs}ms），已中断", e)
        } catch (e: CancellationException) {
            proc.destroyForcibly()
            throw e
        } finally {
            proc.destroyForcibly()
            pool.shutdownNow()
            tempScript.delete()
        }
    }

    override suspend fun precheck(
        script: String,
        pluginId: String,
        requiredFunctions: List<Pair<String, Boolean>>,
    ) {
        if (script.isBlank()) throw PluginException("main.js 不能为空")
        val checks = requiredFunctions.map { it.first }.distinct()
            .joinToString(",") { fn -> """[${PluginJsEngine.jsStringLiteral(fn)}, typeof $fn]""" }
        val probe = """(() => JSON.stringify([$checks].filter((p) => p[1] !== "function").map((p) => p[0])))()"""
        val missingJson = try {
            execute(
                script = script,
                scriptName = "$pluginId/precheck.js",
                bridges = emptyMap(),
                preamble = PluginBridges.MIO_BRIDGE_PREAMBLE,
                entryExpression = probe,
                timeoutMs = 10_000L,
            ) ?: "[]"
        } catch (e: PluginSandboxException) {
            throw PluginException("main.js 预检失败：${e.message}")
        }
        val missing = json.decodeFromString(ListSerializer(String.serializer()), missingJson)
        if (missing.isNotEmpty()) {
            val first = missing.first()
            val isTool = requiredFunctions.firstOrNull { it.first == first }?.second == true
            val label = if (isTool) "工具函数" else "运行钩子函数"
            throw PluginException("main.js 缺少$label $first（JS 契约：须定义同名函数）")
        }
    }

    private fun handleRpc(raw: String, bridges: Map<String, PluginBridge>): String {
        val req = json.decodeFromString(RpcRequest.serializer(), raw)
        val bridge = bridges[req.name]
            ?: return json.encodeToString(RpcResponse.serializer(), RpcResponse(req.id, false, error = "未授权或未注册的宿主桥：${req.name}"))
        return try {
            val value = kotlinx.coroutines.runBlocking { bridge.call(req.args) }
            json.encodeToString(RpcResponse.serializer(), RpcResponse(req.id, true, value = value))
        } catch (e: Throwable) {
            json.encodeToString(RpcResponse.serializer(), RpcResponse(req.id, false, error = e.message ?: e.javaClass.simpleName))
        }
    }

    @Serializable
    private data class DoneEnvelope(val __done: Boolean = true, val ok: Boolean, val value: String? = null, val error: String? = null)

    companion object {
        private const val RPC_PREFIX = "__MIO_RPC__:"
        private const val DONE_PREFIX = "__MIO_DONE__:"

        private const val NODE_RPC_BOOTSTRAP = """
            const __mio_rl = require("readline").createInterface({ input: process.stdin, crlfDelay: Infinity });
            const __mio_allowed = new Set([__ALLOWED_BRIDGES__]);
            function __mio_has(name) { return __mio_allowed.has(name); }
            let __mio_seq = 1;
            const __mio_pending = new Map();
            __mio_rl.on("line", (line) => {
              let resp;
              try { resp = JSON.parse(line); } catch (_) { return; }
              const item = __mio_pending.get(resp.id);
              if (!item) return;
              __mio_pending.delete(resp.id);
              if (resp.ok) item.resolve(resp.value === undefined ? null : resp.value);
              else item.reject(new Error(resp.error || "宿主桥调用失败"));
            });
            function __mio_emit(obj) {
              process.stdout.write("$DONE_PREFIX" + JSON.stringify(obj) + "\n", () => {
                __mio_rl.close();
                process.exit(0);
              });
            }
            async function __mio_call(name, args) {
              if (!__mio_allowed.has(name)) throw new Error("未授权的宿主桥：" + name);
              const id = __mio_seq++;
              const list = Array.isArray(args) ? args.map((v) => (v === undefined || v === null) ? "" : String(v)) : [];
              return await new Promise((resolve, reject) => {
                __mio_pending.set(id, { resolve, reject });
                process.stdout.write("$RPC_PREFIX" + JSON.stringify({ id, name, args: list }) + "\n");
              });
            }
        """
    }
}
