package com.mine.mio.core.plugin

import com.mine.mio.core.domain.coroutines.runSuspendCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.atomic.AtomicInteger

// 桌面端 Node.js 沙箱常驻池（P1-4）：
// 按 PluginSandboxKey 复用 --permission --disallow-code-generation-from-strings 隔离 Worker 进程，
// preamble + main.js 只加载编译一次，高频钩子经长连接 NDJSON 毫秒级执行；
// 空闲 TTL 自动回收、槽位封顶淘汰、超时/取消/进程异常立刻强杀进程树并重建，安全边界零降级。
internal class NodeJsSandboxPool(
    private val binaryResolver: suspend () -> String,
    private val maxHeapMb: Int,
    private val maxSlots: Int = DEFAULT_MAX_SLOTS,
    private val idleTtlMs: Long = DEFAULT_IDLE_TTL_MS,
) : AutoCloseable {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val poolLock = Any()
    private val slots = LinkedHashMap<PluginSandboxKey, WorkerSlot>(16, 0.75f, true)
    private val evalSeq = AtomicInteger(1)

    // 测试与诊断指标：记录累计冷启的常驻 Worker 进程数。
    val spawnCount = AtomicInteger(0)

    suspend fun executePooled(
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
            val worker = slot.worker?.takeIf { it.proc.isAlive } ?: startWorker(
                slot = slot,
                script = script,
                scriptName = scriptName,
                allowedBridges = bridges.keys.toList(),
                preamble = preamble,
                timeoutMs = timeoutMs,
            )
            runEval(
                key = key,
                slot = slot,
                worker = worker,
                scriptName = scriptName,
                bridges = bridges,
                entryExpression = entryExpression,
                timeoutMs = timeoutMs,
            )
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

    private fun acquireSlot(key: PluginSandboxKey): WorkerSlot {
        val evicted = mutableListOf<WorkerSlot>()
        val slot = synchronized(poolLock) {
            slots[key] ?: run {
                while (slots.size >= maxSlots) {
                    val oldestKey = slots.keys.firstOrNull() ?: break
                    slots.remove(oldestKey)?.let(evicted::add)
                }
                WorkerSlot().also { slots[key] = it }
            }
        }
        evicted.forEach { destroySlot(it) }
        return slot
    }

    private fun pruneIdle() {
        val now = System.currentTimeMillis()
        val expired = synchronized(poolLock) {
            val keys = slots.entries
                .filter { (_, s) -> !s.callMutex.isLocked && s.worker != null && now - s.lastUsedMs > idleTtlMs }
                .map { it.key }
            keys.mapNotNull { slots.remove(it) }
        }
        expired.forEach { destroySlot(it) }
    }

    private suspend fun startWorker(
        slot: WorkerSlot,
        script: String,
        scriptName: String,
        allowedBridges: List<String>,
        preamble: String?,
        timeoutMs: Long,
    ): LiveWorker {
        slot.worker?.let { destroyLiveWorker(it) }
        slot.worker = null
        val resolvedBinary = binaryResolver()
        val initCode = buildString {
            if (!preamble.isNullOrBlank()) {
                append(preamble)
                append('\n')
            }
            append(script)
        }
        val pb = ProcessBuilder(
            resolvedBinary,
            "--permission",
            "--disallow-code-generation-from-strings",
            "--max-old-space-size=${maxHeapMb.coerceAtLeast(16)}",
            "-e",
            POOLED_NODE_RUNNER,
        ).redirectErrorStream(false)
        sanitizeEnvironment(pb.environment())
        val proc = try {
            pb.start()
        } catch (e: IOException) {
            throw PluginSandboxException("未找到可用的 Node.js 运行时（$resolvedBinary），请安装 Node.js 22.13+ 后重试", e)
        }
        spawnCount.incrementAndGet()
        val rpcScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val errText = StringBuilder()
        val errJob = rpcScope.launch {
            runSuspendCatching {
                proc.errorStream.bufferedReader(Charsets.UTF_8).use { errText.append(it.readText()) }
            }
        }
        val worker = LiveWorker(
            proc = proc,
            reader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)),
            writer = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8)),
            rpcScope = rpcScope,
            errJob = errJob,
            errText = errText,
        )
        val initLine = json.encodeToString(
            PoolInitEnvelope.serializer(),
            PoolInitEnvelope(allowed = allowedBridges, code = initCode, filename = scriptName),
        )
        try {
            withTimeout(timeoutMs) {
                coroutineScope {
                    val initDone = java.util.concurrent.atomic.AtomicBoolean(false)
                    val watchdog = launch(Dispatchers.IO) {
                        try {
                            awaitCancellation()
                        } finally {
                            if (!initDone.get()) killProcessTree(proc)
                        }
                    }
                    try {
                        runInterruptible(Dispatchers.IO) {
                            synchronized(worker.writeLock) {
                                worker.writer.write(initLine)
                                worker.writer.newLine()
                                worker.writer.flush()
                            }
                            while (true) {
                                val line = worker.reader.readLine()
                                    ?: throw PluginSandboxException("插件常驻沙箱初始化失败（$scriptName）：${worker.errText.toString().trim().ifEmpty { "进程提前退出" }}")
                                if (line.startsWith(READY_PREFIX)) {
                                    val ready = json.decodeFromString(ReadyEnvelope.serializer(), line.removePrefix(READY_PREFIX))
                                    if (!ready.ok) {
                                        throw PluginSandboxException("插件脚本初始化失败（$scriptName）：${ready.error ?: "JS 异常"}")
                                    }
                                    break
                                }
                            }
                        }
                        initDone.set(true)
                    } finally {
                        watchdog.cancel()
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            destroyLiveWorker(worker)
            throw PluginSandboxException("插件沙箱初始化超时（>${timeoutMs}ms），已终止隔离沙箱", e)
        } catch (e: CancellationException) {
            destroyLiveWorker(worker)
            throw e
        } catch (e: Throwable) {
            destroyLiveWorker(worker)
            throw e
        }
        slot.worker = worker
        slot.lastUsedMs = System.currentTimeMillis()
        return worker
    }

    private suspend fun runEval(
        key: PluginSandboxKey,
        slot: WorkerSlot,
        worker: LiveWorker,
        scriptName: String,
        bridges: Map<String, PluginBridge>,
        entryExpression: String,
        timeoutMs: Long,
    ): String? {
        val evalId = evalSeq.getAndIncrement()
        val evalLine = json.encodeToString(
            PoolEvalEnvelope.serializer(),
            PoolEvalEnvelope(id = evalId, expr = entryExpression, filename = scriptName),
        )
        val callRpcScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val result = withTimeout(timeoutMs) {
                coroutineScope {
                    val evalDone = java.util.concurrent.atomic.AtomicBoolean(false)
                    val watchdog = launch(Dispatchers.IO) {
                        try {
                            awaitCancellation()
                        } finally {
                            if (!evalDone.get()) killProcessTree(worker.proc)
                        }
                    }
                    try {
                        val out = runInterruptible(Dispatchers.IO) {
                            synchronized(worker.writeLock) {
                                worker.writer.write(evalLine)
                                worker.writer.newLine()
                                worker.writer.flush()
                            }
                            while (true) {
                                val line = worker.reader.readLine()
                                if (line == null) {
                                    if (!isActive) return@runInterruptible null
                                    throw PluginSandboxException("插件常驻沙箱异常退出（$scriptName）：${worker.errText.toString().trim().ifEmpty { "EOF" }}")
                                }
                                if (line.startsWith(DONE_PREFIX)) {
                                    val done = json.decodeFromString(PoolDoneEnvelope.serializer(), line.removePrefix(DONE_PREFIX))
                                    if (done.id != evalId) continue
                                    if (!done.ok) {
                                        throw PluginSandboxException("插件脚本执行失败（$scriptName）：${done.error ?: "JS 异常"}")
                                    }
                                    return@runInterruptible done.value
                                }
                                if (line.startsWith(RPC_PREFIX)) {
                                    val payload = line.removePrefix(RPC_PREFIX)
                                    callRpcScope.launch {
                                        val resp = PluginJsRpc.handle(payload, bridges)
                                        synchronized(worker.writeLock) {
                                            runSuspendCatching {
                                                worker.writer.write(resp)
                                                worker.writer.newLine()
                                                worker.writer.flush()
                                            }
                                        }
                                    }
                                }
                            }
                            @Suppress("UNREACHABLE_CODE")
                            null
                        }
                        evalDone.set(true)
                        out
                    } finally {
                        watchdog.cancel()
                    }
                }
            }
            slot.lastUsedMs = System.currentTimeMillis()
            return result
        } catch (e: TimeoutCancellationException) {
            dropSlot(key, slot)
            throw PluginSandboxException("插件执行超时（>${timeoutMs}ms），已终止隔离沙箱", e)
        } catch (e: CancellationException) {
            dropSlot(key, slot)
            throw e
        } catch (e: PluginSandboxException) {
            if (!worker.proc.isAlive) dropSlot(key, slot)
            throw e
        } catch (e: Throwable) {
            dropSlot(key, slot)
            throw PluginSandboxException("插件沙箱执行异常（$scriptName）：${e.message ?: e.javaClass.simpleName}", e)
        } finally {
            callRpcScope.cancel()
        }
    }

    private fun dropSlot(key: PluginSandboxKey, slot: WorkerSlot) {
        synchronized(poolLock) { if (slots[key] === slot) slots.remove(key) }
        destroySlot(slot)
    }

    private fun destroySlot(slot: WorkerSlot) {
        slot.worker?.let { destroyLiveWorker(it) }
        slot.worker = null
    }

    private fun destroyLiveWorker(worker: LiveWorker) {
        worker.errJob.cancel()
        worker.rpcScope.cancel()
        killProcessTree(worker.proc)
    }

    private fun sanitizeEnvironment(env: MutableMap<String, String>) {
        val sysRoot = env.entries.firstOrNull { it.key.equals("SystemRoot", ignoreCase = true) }?.value
        env.clear()
        if (!sysRoot.isNullOrBlank()) env["SystemRoot"] = sysRoot
    }

    private fun killProcessTree(proc: Process) {
        runCatching { proc.toHandle().descendants().forEach { child -> runCatching { child.destroyForcibly() } } }
        runCatching { proc.destroyForcibly() }
    }

    private class WorkerSlot {
        val callMutex = Mutex()
        @Volatile var worker: LiveWorker? = null
        @Volatile var lastUsedMs: Long = System.currentTimeMillis()
    }

    private class LiveWorker(
        val proc: Process, val reader: BufferedReader, val writer: BufferedWriter,
        val rpcScope: CoroutineScope, val errJob: Job, val errText: StringBuilder,
    ) { val writeLock = Any() }

    @Serializable
    private data class PoolInitEnvelope(val type: String = "init", val allowed: List<String>, val code: String, val filename: String)
    @Serializable
    private data class PoolEvalEnvelope(val type: String = "eval", val id: Int, val expr: String, val filename: String)
    @Serializable
    private data class ReadyEnvelope(val ok: Boolean, val error: String? = null)
    @Serializable
    private data class PoolDoneEnvelope(val id: Int, val ok: Boolean, val value: String? = null, val error: String? = null)

    companion object {
        const val DEFAULT_MAX_SLOTS = 8
        const val DEFAULT_IDLE_TTL_MS = 60_000L
        private const val RPC_PREFIX = "__MIO_RPC__:"
        private const val READY_PREFIX = "__MIO_READY__:"
        private const val DONE_PREFIX = "__MIO_DONE__:"

        // 单行无双引号/反斜杠引导脚本（兼容 Windows CreateProcess -e 参数解析）。
        private const val POOLED_NODE_RUNNER =
            "const vm=require('vm');const NL=String.fromCharCode(10);" +
            "const rl=require('readline').createInterface({input:process.stdin,crlfDelay:Infinity});" +
            "let sandbox=null;let allowed=new Set();let seq=1;const pending=new Map();" +
            "function writeLine(prefix,obj){process.stdout.write(prefix+JSON.stringify(obj)+NL);}" +
            "function hostHas(name){return allowed.has(String(name));}" +
            "async function hostCall(name,args){const key=String(name);if(!allowed.has(key))throw new Error('未授权的宿主桥：'+key);" +
            "const id=seq++;const list=Array.isArray(args)?args.map((v)=>(v===undefined||v===null)?'':String(v)):[];" +
            "return await new Promise((resolve,reject)=>{pending.set(id,{resolve,reject});writeLine('$RPC_PREFIX',{id,name:key,args:list});});}" +
            "rl.on('close',()=>{process.exit(0);});" +
            "rl.on('line',(line)=>{let msg;try{msg=JSON.parse(line);}catch(_){return;}" +
            "if(msg.type==='init'){allowed=new Set(Array.isArray(msg.allowed)?msg.allowed:[]);const noop=()=>{};" +
            "sandbox=vm.createContext({__mio_has:hostHas,__mio_call:hostCall,console:Object.freeze({log:noop,info:noop,warn:noop,error:noop,debug:noop})," +
            "setTimeout,clearTimeout,URL,URLSearchParams,TextEncoder,TextDecoder,atob,btoa},{codeGeneration:{strings:false,wasm:false}});" +
            "try{new vm.Script(String(msg.code||''),{filename:String(msg.filename||'plugin.js'),importModuleDynamically:()=>{throw new Error('动态 import 被沙箱禁止');}}).runInContext(sandbox);" +
            "writeLine('$READY_PREFIX',{ok:true});}catch(e){writeLine('$READY_PREFIX',{ok:false,error:(e&&e.message)?String(e.message):String(e)});process.exit(1);}return;}" +
            "if(msg.type==='eval'){const evalId=msg.id;(async()=>{try{" +
            "const out=await new vm.Script('(async()=>await ('+String(msg.expr||'')+'))()',{filename:String(msg.filename||'eval.js'),importModuleDynamically:()=>{throw new Error('动态 import 被沙箱禁止');}}).runInContext(sandbox);" +
            "writeLine('$DONE_PREFIX',{id:evalId,ok:true,value:(out===undefined||out===null)?null:String(out)});" +
            "}catch(e){writeLine('$DONE_PREFIX',{id:evalId,ok:false,error:(e&&e.message)?String(e.message):String(e)});}})();return;}" +
            "const item=pending.get(msg.id);if(!item)return;pending.delete(msg.id);" +
            "if(msg.ok)item.resolve(msg.value===undefined?null:msg.value);else item.reject(new Error(msg.error||'宿主桥调用失败'));});"
    }
}
