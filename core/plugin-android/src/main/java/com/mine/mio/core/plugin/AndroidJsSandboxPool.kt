package com.mine.mio.core.plugin

import androidx.javascriptengine.EvaluationFailedException
import androidx.javascriptengine.EvaluationResultSizeLimitExceededException
import androidx.javascriptengine.IsolateTerminatedException
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import androidx.javascriptengine.MemoryLimitExceededException
import androidx.javascriptengine.Message
import androidx.javascriptengine.MessagePort
import androidx.javascriptengine.MessagePortClient
import androidx.javascriptengine.SandboxDeadException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.concurrent.Executor

// Android 跨进程 V8 Isolate 常驻池（P1-4）：
// 按 PluginSandboxKey 复用同一 JavaScriptIsolate + MessagePort，preamble + main.js 只加载编译一次，
// 高频钩子直接评估入口表达式；空闲 60s 自动销毁、封顶 8 槽、超时/OOM/进程死亡立刻强杀淘汰。
internal class AndroidJsSandboxPool(
    private val ensureSandbox: suspend () -> JavaScriptSandbox,
    private val createIsolate: (JavaScriptSandbox) -> JavaScriptIsolate,
    private val invalidateSandbox: suspend (JavaScriptSandbox) -> Unit,
    private val awaitEval: suspend (JavaScriptIsolate, String) -> String,
    private val directExecutor: Executor,
    private val maxHeapSizeBytes: Long,
    private val maxReturnSizeBytes: Int,
    private val maxSlots: Int = DEFAULT_MAX_SLOTS,
    private val idleTtlMs: Long = DEFAULT_IDLE_TTL_MS,
) : AutoCloseable {

    private val poolLock = Any()
    private val slots = LinkedHashMap<PluginSandboxKey, IsolateSlot>(16, 0.75f, true)

    suspend fun executePooled(
        key: PluginSandboxKey,
        script: String,
        scriptName: String,
        bridges: Map<String, PluginBridge>,
        preamble: String?,
        entryExpression: String,
        timeoutMs: Long,
    ): String? {
        return try {
            executeOnce(key, script, scriptName, bridges, preamble, entryExpression, timeoutMs)
        } catch (_: SandboxDeadException) {
            try {
                executeOnce(key, script, scriptName, bridges, preamble, entryExpression, timeoutMs)
            } catch (e: SandboxDeadException) {
                throw PluginSandboxException("插件沙箱进程异常退出，重试后仍失败", e)
            }
        }
    }

    fun evict(pluginId: String) {
        val victims = synchronized(poolLock) {
            val matched = slots.entries.filter { it.key.pluginId == pluginId }.map { it.key to it.value }
            matched.forEach { (k, _) -> slots.remove(k) }
            matched.map { it.second }
        }
        victims.forEach { destroySlot(it) }
    }

    override fun close() {
        val all = synchronized(poolLock) {
            val copy = slots.values.toList()
            slots.clear()
            copy
        }
        all.forEach { destroySlot(it) }
    }

    private suspend fun executeOnce(
        key: PluginSandboxKey,
        script: String,
        scriptName: String,
        bridges: Map<String, PluginBridge>,
        preamble: String?,
        entryExpression: String,
        timeoutMs: Long,
    ): String? {
        pruneIdle()
        val slot = acquireSlot(key)
        return slot.callMutex.withLock {
            val sb = ensureSandbox()
            val live = slot.live?.takeIf { it.sandbox === sb } ?: createLive(
                slot = slot,
                sb = sb,
                script = script,
                bridges = bridges,
                preamble = preamble,
                timeoutMs = timeoutMs,
            )
            live.activeBridges = bridges
            try {
                val raw = withTimeout(timeoutMs) {
                    awaitEval(live.isolate, PluginJsRpc.buildPooledEntryScript(entryExpression))
                }
                slot.lastUsedMs = System.currentTimeMillis()
                if (raw == PluginJsRpc.NULL_SENTINEL) null else raw
            } catch (e: TimeoutCancellationException) {
                dropSlot(key, slot)
                throw PluginSandboxException("插件执行超时（>${timeoutMs}ms），已终止隔离沙箱", e)
            } catch (e: CancellationException) {
                dropSlot(key, slot)
                throw e
            } catch (e: MemoryLimitExceededException) {
                dropSlot(key, slot)
                invalidateSandbox(sb)
                throw PluginSandboxException("插件内存超限（>${maxHeapSizeBytes / (1024 * 1024)}MB），隔离沙箱已终止", e)
            } catch (e: SandboxDeadException) {
                dropSlot(key, slot)
                invalidateSandbox(sb)
                throw e
            } catch (e: IsolateTerminatedException) {
                dropSlot(key, slot)
                throw PluginSandboxException("插件隔离实例已终止：${e.message ?: "未知原因"}", e)
            } catch (e: EvaluationResultSizeLimitExceededException) {
                throw PluginSandboxException("插件返回值超过大小限制（>${maxReturnSizeBytes / 1024}KB）", e)
            } catch (e: EvaluationFailedException) {
                throw PluginSandboxException("插件脚本执行失败（$scriptName）：${e.message ?: "JS 异常"}", e)
            } catch (e: PluginSandboxException) {
                throw e
            } catch (e: Throwable) {
                dropSlot(key, slot)
                throw PluginSandboxException("插件沙箱执行异常（$scriptName）：${e.message ?: e.javaClass.simpleName}", e)
            } finally {
                live.activeBridges = emptyMap()
            }
        }
    }

    private suspend fun createLive(
        slot: IsolateSlot,
        sb: JavaScriptSandbox,
        script: String,
        bridges: Map<String, PluginBridge>,
        preamble: String?,
        timeoutMs: Long,
    ): LiveIsolate {
        slot.live?.let { destroyLive(it) }
        slot.live = null
        val isolate = createIsolate(sb)
        val rpcScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val live = LiveIsolate(sb, isolate, rpcScope)
        live.activeBridges = bridges
        try {
            if (bridges.isNotEmpty() && sb.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_MESSAGE_PORTS)) {
                var hostPort: MessagePort? = null
                val client = MessagePortClient { msg ->
                    if (msg.type != Message.TYPE_STRING) return@MessagePortClient
                    val raw = msg.string
                    val currentBridges = live.activeBridges
                    rpcScope.launch {
                        val response = PluginJsRpc.handle(raw, currentBridges)
                        runCatching { hostPort?.postMessage(Message.createStringMessage(response)) }
                    }
                }
                hostPort = isolate.createMessageChannel(PluginJsRpc.BRIDGE_PORT_NAME, directExecutor, client)
                live.port = hostPort
            }
            val initScript = PluginJsRpc.buildInitScript(bridges.keys, preamble, script)
            withTimeout(timeoutMs) { awaitEval(isolate, initScript) }
            slot.live = live
            slot.lastUsedMs = System.currentTimeMillis()
            return live
        } catch (e: Throwable) {
            destroyLive(live)
            throw e
        }
    }

    private fun acquireSlot(key: PluginSandboxKey): IsolateSlot {
        val evicted = mutableListOf<IsolateSlot>()
        val slot = synchronized(poolLock) {
            slots[key] ?: run {
                while (slots.size >= maxSlots) {
                    val oldest = slots.keys.firstOrNull() ?: break
                    slots.remove(oldest)?.let(evicted::add)
                }
                IsolateSlot().also { slots[key] = it }
            }
        }
        evicted.forEach { destroySlot(it) }
        return slot
    }

    private fun pruneIdle() {
        val now = System.currentTimeMillis()
        val expired = synchronized(poolLock) {
            val keys = slots.entries
                .filter { (_, s) -> !s.callMutex.isLocked && s.live != null && now - s.lastUsedMs > idleTtlMs }
                .map { it.key }
            keys.mapNotNull { slots.remove(it) }
        }
        expired.forEach { destroySlot(it) }
    }

    private fun dropSlot(key: PluginSandboxKey, slot: IsolateSlot) {
        synchronized(poolLock) {
            if (slots[key] === slot) slots.remove(key)
        }
        destroySlot(slot)
    }

    private fun destroySlot(slot: IsolateSlot) {
        slot.live?.let { destroyLive(it) }
        slot.live = null
    }

    private fun destroyLive(live: LiveIsolate) {
        live.rpcScope.cancel()
        runCatching { live.port?.close() }
        runCatching { live.isolate.close() }
    }

    private class IsolateSlot {
        val callMutex = Mutex()
        @Volatile var live: LiveIsolate? = null
        @Volatile var lastUsedMs: Long = System.currentTimeMillis()
    }

    private class LiveIsolate(
        val sandbox: JavaScriptSandbox,
        val isolate: JavaScriptIsolate,
        val rpcScope: CoroutineScope,
    ) {
        @Volatile var port: MessagePort? = null
        @Volatile var activeBridges: Map<String, PluginBridge> = emptyMap()
    }

    companion object {
        const val DEFAULT_MAX_SLOTS = 8
        const val DEFAULT_IDLE_TTL_MS = 60_000L
    }
}
