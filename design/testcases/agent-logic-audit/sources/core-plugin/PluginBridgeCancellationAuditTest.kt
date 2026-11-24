package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginMessageSummary
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PluginBridgeCancellationAuditTest {
    @Test
    fun `cancelling RPC scope cancels pending host mutation`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val writes = AtomicInteger()
        val append: suspend () -> PluginMessageSummary = {
            entered.complete(Unit)
            release.await()
            writes.incrementAndGet()
            PluginMessageSummary("m", "s", "user", "late mutation")
        }
        val host = Proxy.newProxyInstance(PluginHostApi::class.java.classLoader,
            arrayOf(PluginHostApi::class.java)) { _, method, args ->
            if (method.name == "appendMessage") {
                @Suppress("UNCHECKED_CAST")
                val continuation = args!!.last() as Continuation<PluginMessageSummary>
                append.startCoroutineUninterceptedOrReturn(continuation)
            } else null
        } as PluginHostApi
        val manifest = PluginManifestParser.parse("""
            {"id":"cancel_probe","name":"Cancel probe","version":"1.0.0",
             "permissions":["messages.write"],"tools":[]}
        """.trimIndent())
        val bridges = PluginHostBridges.forPlugin(manifest, host)
        // Same RPC scope and handle call as AndroidJsSandboxEngine's MessagePort worker.
        val rpcScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val worker = rpcScope.launch {
            PluginJsRpc.handle(
                """{"id":1,"name":"__mio_messages_append","args":["s","{\"text\":\"late mutation\"}"]}""",
                bridges,
            )
        }
        try {
            withTimeout(2_000) { entered.await() }
            rpcScope.cancel()
            release.complete(Unit)
            withTimeout(2_000) { worker.join() }
            assertEquals(0, writes.get(), "Closing the isolate must cancel its in-flight suspend host call")
        } finally {
            release.complete(Unit)
            rpcScope.cancel()
        }
    }
}
