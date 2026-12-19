package com.mine.mio.core.plugin

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// 跨进程 Node.js V8 隔离沙箱引擎（Windows / Linux / macOS 纯 JVM 宿主用，需 Node.js 22.13+）：
// 1. 进程级收口：`--permission`（零 fs / child_process / worker / addon 授权）+
//    `--disallow-code-generation-from-strings`（全 V8 域禁用 eval / Function / 宿主 constructor 逃逸）+
//    `--max-old-space-size` 堆限 + 清空宿主敏感环境变量 + 看门狗超时/取消强杀进程树；
// 2. Realm 级隔离：经 stdin NDJSON 投递脚本并在独立 `vm.createContext` 中执行，
//    仅暴露 `__mio_has` / `__mio_call` 与纯 Web/ES 基础全局，禁用 `require`/`process`/`fetch`/`import()`。
class NodeJsSandboxEngine private constructor(
    private val binaryResolver: suspend () -> String,
    private val maxHeapMb: Int = DEFAULT_MAX_HEAP_MB,
) : PluginJsEngine {

    constructor(
        nodeBinary: String = "node",
        maxHeapMb: Int = DEFAULT_MAX_HEAP_MB,
    ) : this(binaryResolver = { nodeBinary }, maxHeapMb = maxHeapMb)

    constructor(
        managedRuntime: ManagedNodeRuntime,
        maxHeapMb: Int = DEFAULT_MAX_HEAP_MB,
    ) : this(binaryResolver = managedRuntime::ensureReady, maxHeapMb = maxHeapMb)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    internal val pool = NodeJsSandboxPool(binaryResolver = binaryResolver, maxHeapMb = maxHeapMb)

    override suspend fun executePooled(
        key: PluginSandboxKey,
        script: String,
        scriptName: String,
        bridges: Map<String, PluginBridge>,
        preamble: String?,
        entryExpression: String,
        timeoutMs: Long,
    ): String? = pool.executePooled(key, script, scriptName, bridges, preamble, entryExpression, timeoutMs)

    override fun evict(pluginId: String) = pool.evict(pluginId)

    override fun close() = pool.close()

    override suspend fun execute(
        script: String,
        scriptName: String,
        bridges: Map<String, PluginBridge>,
        preamble: String?,
        entryExpression: String,
        timeoutMs: Long,
    ): String? {
        val resolvedBinary = binaryResolver()
        val pluginCode = buildString {
            if (!preamble.isNullOrBlank()) {
                append(preamble)
                append('\n')
            }
            append(script)
            append('\n')
            append("(async () => await ($entryExpression))()")
        }
        val initLine = json.encodeToString(
            InitEnvelope.serializer(),
            InitEnvelope(
                allowed = bridges.keys.toList(),
                code = pluginCode,
                filename = scriptName,
            ),
        )

        val pb = ProcessBuilder(
            resolvedBinary,
            "--permission",
            "--disallow-code-generation-from-strings",
            "--max-old-space-size=${maxHeapMb.coerceAtLeast(16)}",
            "-e",
            NODE_SANDBOX_RUNNER,
        ).redirectErrorStream(false)
        sanitizeEnvironment(pb.environment())

        val proc = try {
            pb.start()
        } catch (e: IOException) {
            throw PluginSandboxException("未找到可用的 Node.js 运行时（$resolvedBinary），请安装 Node.js 22.13+ 后重试", e)
        }

        val rpcScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val writeLock = Any()
        val errBuf = BoundedStderrBuffer()
        val errJob = rpcScope.launch {
            runSuspendCatching { errBuf.drainFrom(proc.errorStream) }
        }
        try {
            return withTimeout(timeoutMs) {
                coroutineScope {
                    // 取消/超时看门狗：Windows 管道 readLine 不可被 Thread.interrupt 唤醒，必须先杀进程树关闭管道
                    val killWatchdog = launch(Dispatchers.IO) {
                        try {
                            awaitCancellation()
                        } finally {
                            killProcessTree(proc)
                        }
                    }
                    try {
                        runInterruptible(Dispatchers.IO) {
                            val reader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))
                            val writer = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
                            synchronized(writeLock) {
                                runSuspendCatching {
                                    writer.write(initLine)
                                    writer.newLine()
                                    writer.flush()
                                }
                            }
                            var result: String? = null
                            var finished = false
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.startsWith(DONE_PREFIX)) {
                                    val payload = line.removePrefix(DONE_PREFIX)
                                    val obj = json.decodeFromString(DoneEnvelope.serializer(), payload)
                                    finished = true
                                    if (!obj.ok) {
                                        throw PluginSandboxException("插件脚本执行失败（$scriptName）：${obj.error ?: "JS 异常"}")
                                    }
                                    result = obj.value
                                    break
                                }
                                if (line.startsWith(RPC_PREFIX)) {
                                    val payload = line.removePrefix(RPC_PREFIX)
                                    rpcScope.launch {
                                        val resp = PluginJsRpc.handle(payload, bridges)
                                        synchronized(writeLock) {
                                            runSuspendCatching {
                                                writer.write(resp)
                                                writer.newLine()
                                                writer.flush()
                                            }
                                        }
                                    }
                                }
                            }
                            proc.waitFor()
                            if (!finished) {
                                val stderr = errBuf.snapshot()
                                val msg = stderr.ifEmpty { "Node.js 沙箱进程异常退出（exit=${proc.exitValue()}）" }
                                throw PluginSandboxException("插件脚本执行失败（$scriptName）：$msg")
                            }
                            result
                        }
                    } finally {
                        killWatchdog.cancel()
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            killProcessTree(proc)
            throw PluginSandboxException("插件执行超时（>${timeoutMs}ms），已终止隔离沙箱", e)
        } catch (e: CancellationException) {
            killProcessTree(proc)
            throw e
        } finally {
            errJob.cancel()
            rpcScope.cancel()
            killProcessTree(proc)
        }
    }

    override suspend fun precheck(
        script: String,
        pluginId: String,
        requiredFunctions: List<Pair<String, Boolean>>,
    ) {
        PluginJsRpc.precheckWith(this, script, pluginId, requiredFunctions)
    }

    private fun sanitizeEnvironment(env: MutableMap<String, String>) {
        val sysRoot = env.entries.firstOrNull { it.key.equals("SystemRoot", ignoreCase = true) }?.value
        env.clear()
        if (!sysRoot.isNullOrBlank()) {
            env["SystemRoot"] = sysRoot
        }
    }

    private fun killProcessTree(proc: Process) {
        runCatching {
            proc.toHandle().descendants().forEach { child -> runCatching { child.destroyForcibly() } }
        }
        runCatching { proc.destroyForcibly() }
    }

    @Serializable
    private data class InitEnvelope(
        val allowed: List<String>,
        val code: String,
        val filename: String,
    )

    @Serializable
    private data class DoneEnvelope(
        val __done: Boolean = true,
        val ok: Boolean,
        val value: String? = null,
        val error: String? = null,
    )

    companion object {
        const val DEFAULT_MAX_HEAP_MB = 64
        private const val RPC_PREFIX = "__MIO_RPC__:"
        private const val DONE_PREFIX = "__MIO_DONE__:"

        // Windows CreateProcess 会吞掉 -e 参数里的双引号与换行，故引导脚本全用单引号且保持单行（零双引号、零反斜杠）。
        private const val NODE_SANDBOX_RUNNER =
            "const vm=require('vm');" +
            "const NL=String.fromCharCode(10);" +
            "const rl=require('readline').createInterface({input:process.stdin,crlfDelay:Infinity});" +
            "let initialized=false;let allowed=new Set();let seq=1;const pending=new Map();" +
            "function emitDone(obj){process.stdout.write('$DONE_PREFIX'+JSON.stringify(obj)+NL,()=>{rl.close();process.exit(0);});}" +
            "function hostHas(name){return allowed.has(String(name));}" +
            "async function hostCall(name,args){" +
            "const key=String(name);if(!allowed.has(key))throw new Error('未授权的宿主桥：'+key);" +
            "const id=seq++;const list=Array.isArray(args)?args.map((v)=>(v===undefined||v===null)?'':String(v)):[];" +
            "return await new Promise((resolve,reject)=>{pending.set(id,{resolve,reject});" +
            "process.stdout.write('$RPC_PREFIX'+JSON.stringify({id,name:key,args:list})+NL);});}" +
            "rl.on('line',(line)=>{" +
            "if(!initialized){initialized=true;let init;" +
            "try{init=JSON.parse(line);}catch(e){emitDone({__done:true,ok:false,error:'初始化载荷解析失败'});return;}" +
            "allowed=new Set(Array.isArray(init.allowed)?init.allowed:[]);" +
            "const noop=()=>{};" +
            "const sandbox=vm.createContext({" +
            "__mio_has:hostHas,__mio_call:hostCall," +
            "console:Object.freeze({log:noop,info:noop,warn:noop,error:noop,debug:noop})," +
            "setTimeout,clearTimeout,URL,URLSearchParams,TextEncoder,TextDecoder,atob,btoa" +
            "},{codeGeneration:{strings:false,wasm:false}});" +
            "(async()=>{try{" +
            "const compiled=new vm.Script(String(init.code||''),{" +
            "filename:String(init.filename||'plugin.js')," +
            "importModuleDynamically:()=>{throw new Error('动态 import 被沙箱禁止');}" +
            "});" +
            "const out=await compiled.runInContext(sandbox);" +
            "emitDone({__done:true,ok:true,value:(out===undefined||out===null)?null:String(out)});" +
            "}catch(e){emitDone({__done:true,ok:false,error:(e&&e.message)?String(e.message):String(e)});}" +
            "})();return;}" +
            "let resp;try{resp=JSON.parse(line);}catch(_){return;}" +
            "const item=pending.get(resp.id);if(!item)return;pending.delete(resp.id);" +
            "if(resp.ok)item.resolve(resp.value===undefined?null:resp.value);" +
            "else item.reject(new Error(resp.error||'宿主桥调用失败'));" +
            "});"
    }
}

// 线程安全的有界子进程 stderr 排空器：持续读空管道避免子进程写满阻塞，同时仅保留前 64 KiB 杜绝 console.error 死循环打爆宿主堆内存。
internal class BoundedStderrBuffer(
    private val maxBytes: Int = MAX_STDERR_BYTES,
) {
    private val lock = Any()
    private val out = ByteArrayOutputStream(minOf(maxBytes, 4096))
    private var truncated = false

    fun drainFrom(stream: InputStream) {
        val chunk = ByteArray(4096)
        stream.use { input ->
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                if (n == 0) continue
                synchronized(lock) {
                    val remaining = maxBytes - out.size()
                    if (remaining > 0) {
                        val take = minOf(n, remaining)
                        out.write(chunk, 0, take)
                        if (take < n) truncated = true
                    } else {
                        truncated = true
                    }
                }
            }
        }
    }

    fun snapshot(): String = synchronized(lock) {
        val text = out.toByteArray().toString(Charsets.UTF_8).trim()
        if (truncated && text.isNotEmpty()) "$text\n...(stderr 超过 ${maxBytes / 1024} KiB 已截断)" else text
    }

    companion object {
        const val MAX_STDERR_BYTES = 64 * 1024
    }
}
