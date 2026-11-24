package com.mine.mio.core.plugin

import android.content.Context
import androidx.javascriptengine.EvaluationFailedException
import androidx.javascriptengine.EvaluationResultSizeLimitExceededException
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.IsolateTerminatedException
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import androidx.javascriptengine.MemoryLimitExceededException
import androidx.javascriptengine.Message
import androidx.javascriptengine.MessagePort
import androidx.javascriptengine.MessagePortClient
import androidx.javascriptengine.SandboxDeadException
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// Google Jetpack JavaScriptEngine 跨进程 V8 沙箱引擎：
// - 独立隔离进程（isolatedProcess）+ 堆内存硬上限 + 墙钟超时强杀 Isolate + OOM/进程回收自动恢复
// - 基于 1.1+ MessagePort 双向异步 RPC 承载全部 mio.* 权限门控桥，原生支持 ES2023+ 与 Promise.all 并发调用
class AndroidJsSandboxEngine(
    private val context: Context,
    private val maxHeapSizeBytes: Long = DEFAULT_MAX_HEAP_BYTES,
    private val maxReturnSizeBytes: Int = DEFAULT_MAX_RETURN_BYTES,
) : PluginJsEngine {

    private val json = Json { ignoreUnknownKeys = true }
    private val sandboxMutex = Mutex()
    private val directExecutor = Executor { it.run() }

    @Volatile
    private var sandbox: JavaScriptSandbox? = null

    override suspend fun execute(
        script: String,
        scriptName: String,
        bridges: Map<String, PluginBridge>,
        preamble: String?,
        entryExpression: String,
        timeoutMs: Long,
    ): String? {
        return try {
            executeOnce(script, scriptName, bridges, preamble, entryExpression, timeoutMs)
        } catch (_: SandboxDeadException) {
            // 隔离沙箱进程若被系统后台回收或前次 OOM 拖死，透明重建新沙箱进程重试一次。
            try {
                executeOnce(script, scriptName, bridges, preamble, entryExpression, timeoutMs)
            } catch (e: SandboxDeadException) {
                throw PluginSandboxException("插件沙箱进程异常退出，重试后仍失败", e)
            }
        }
    }

    private suspend fun executeOnce(
        script: String,
        scriptName: String,
        bridges: Map<String, PluginBridge>,
        preamble: String?,
        entryExpression: String,
        timeoutMs: Long,
    ): String? {
        val sb = ensureSandbox()
        val isolate = createIsolate(sb)
        val rpcScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var port: MessagePort? = null
        try {
            if (bridges.isNotEmpty() && sb.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_MESSAGE_PORTS)) {
                var hostPort: MessagePort? = null
                val client = MessagePortClient { msg ->
                    if (msg.type != Message.TYPE_STRING) return@MessagePortClient
                    val raw = msg.string
                    rpcScope.launch {
                        val response = PluginJsRpc.handle(raw, bridges)
                        runCatching { hostPort?.postMessage(Message.createStringMessage(response)) }
                    }
                }
                hostPort = isolate.createMessageChannel(PluginJsRpc.BRIDGE_PORT_NAME, directExecutor, client)
                port = hostPort
            }
            val fullScript = PluginJsRpc.buildEvaluationScript(
                allowedBridges = bridges.keys,
                preamble = preamble,
                userScript = script,
                entryExpression = entryExpression,
            )
            val rawResult = withTimeout(timeoutMs) {
                isolate.evaluateJavaScriptAsync(fullScript).awaitFuture()
            }
            return if (rawResult == PluginJsRpc.NULL_SENTINEL) null else rawResult
        } catch (e: TimeoutCancellationException) {
            throw PluginSandboxException("插件执行超时（>${timeoutMs}ms），已终止隔离沙箱", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: MemoryLimitExceededException) {
            // 实机实证：部分 WebView 实现在 Isolate OOM 时会同步结束隔离进程，主动失效旧引用保证下一次调用秒级自愈。
            invalidateSandbox(sb)
            throw PluginSandboxException("插件内存超限（>${maxHeapSizeBytes / (1024 * 1024)}MB），隔离沙箱已终止", e)
        } catch (e: SandboxDeadException) {
            invalidateSandbox(sb)
            throw e
        } catch (e: IsolateTerminatedException) {
            throw PluginSandboxException("插件隔离实例已终止：${e.message ?: "未知原因"}", e)
        } catch (e: EvaluationResultSizeLimitExceededException) {
            throw PluginSandboxException("插件返回值超过大小限制（>${maxReturnSizeBytes / 1024}KB）", e)
        } catch (e: EvaluationFailedException) {
            throw PluginSandboxException("插件脚本执行失败（$scriptName）：${e.message ?: "JS 异常"}", e)
        } catch (e: PluginSandboxException) {
            throw e
        } catch (e: Throwable) {
            throw PluginSandboxException("插件沙箱执行异常（$scriptName）：${e.message ?: e.javaClass.simpleName}", e)
        } finally {
            rpcScope.cancel()
            runCatching { port?.close() }
            runCatching { isolate.close() }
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
                timeoutMs = PRECHECK_TIMEOUT_MS,
            ) ?: "[]"
        } catch (e: PluginSandboxException) {
            throw PluginException("main.js 预检失败：${e.message}")
        }
        val missing = runCatching {
            json.decodeFromString(ListSerializer(String.serializer()), missingJson)
        }.getOrDefault(emptyList())
        if (missing.isNotEmpty()) {
            val first = missing.first()
            val isTool = requiredFunctions.firstOrNull { it.first == first }?.second == true
            val label = if (isTool) "工具函数" else "运行钩子函数"
            throw PluginException("main.js 缺少$label $first（JS 契约：须定义同名函数）")
        }
    }

    override fun close() {
        val current = sandbox
        sandbox = null
        runCatching { current?.close() }
    }

    private suspend fun ensureSandbox(): JavaScriptSandbox {
        sandbox?.let { return it }
        return sandboxMutex.withLock {
            sandbox?.let { return it }
            if (!JavaScriptSandbox.isSupported()) {
                throw PluginSandboxException("当前设备的系统 WebView 不支持 Jetpack JavaScriptSandbox，请更新 Android System WebView")
            }
            val instance = JavaScriptSandbox.createConnectedInstanceAsync(context.applicationContext).awaitFuture()
            if (!instance.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_PROMISE_RETURN)) {
                instance.close()
                throw PluginSandboxException("当前系统 WebView 过旧，缺少 JS_FEATURE_PROMISE_RETURN 特性，请更新系统 WebView")
            }
            if (!instance.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_MESSAGE_PORTS)) {
                instance.close()
                throw PluginSandboxException("当前系统 WebView 过旧，缺少 JS_FEATURE_MESSAGE_PORTS 特性，请更新系统 WebView")
            }
            sandbox = instance
            instance
        }
    }

    private suspend fun invalidateSandbox(dead: JavaScriptSandbox) {
        sandboxMutex.withLock {
            if (sandbox === dead) {
                sandbox = null
                runCatching { dead.close() }
            }
        }
    }

    private fun createIsolate(sb: JavaScriptSandbox): JavaScriptIsolate {
        val params = IsolateStartupParameters().apply {
            if (sb.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
                setMaxHeapSizeBytes(maxHeapSizeBytes)
            }
            if (sb.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT)) {
                setMaxEvaluationReturnSizeBytes(maxReturnSizeBytes)
            }
        }
        return sb.createIsolate(params)
    }

    private suspend fun <T> ListenableFuture<T>.awaitFuture(): T = suspendCancellableCoroutine { cont ->
        addListener(
            {
                try {
                    cont.resume(get())
                } catch (e: java.util.concurrent.ExecutionException) {
                    cont.resumeWithException(e.cause ?: e)
                } catch (e: Throwable) {
                    cont.resumeWithException(e)
                }
            },
            directExecutor,
        )
        cont.invokeOnCancellation { cancel(true) }
    }

    companion object {
        private const val PRECHECK_TIMEOUT_MS = 10_000L
        const val DEFAULT_MAX_HEAP_BYTES = 64L * 1024L * 1024L
        const val DEFAULT_MAX_RETURN_BYTES = 2 * 1024 * 1024
    }
}
