package com.mine.mio.core.domain.harness

import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.model.log.MineLog
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException

// 统一资源回收句柄：服务、事件监听、钩子与插件作用域均由此释放。
fun interface HarnessDisposable {
    fun dispose()

    companion object {
        val NOOP = HarnessDisposable {}
    }
}

// 强类型事件键：Kotlin 内置插件享编译期类型安全，外部动态桥亦可按 name 订阅同一总线。
data class HarnessEventKey<P, R>(val name: String)

// 作用域匹配上下文：四级作用域（Global / Assistant / Session / Run）过滤入参。
data class HarnessScopeMatch(
    val sessionId: String? = null,
    val assistantId: String? = null,
    val runId: String? = null,
) {
    fun matches(scope: HookScope): Boolean = scope.matches(sessionId, assistantId, runId)

    companion object {
        val GLOBAL = HarnessScopeMatch()
    }
}

// 开放事件与洋葱中间件总线：支持 emit（容错广播）、serial（顺序串行）与 waterfall（洋葱包裹/短路）。
class HarnessEventBus {
    private val seq = AtomicLong(0L)
    private val listeners = CopyOnWriteArrayList<ListenerEntry>()
    private val rawObservers = CopyOnWriteArrayList<RawObserverEntry>()
    private val middlewares = CopyOnWriteArrayList<MiddlewareEntry>()

    private data class ListenerEntry(
        val token: Long,
        val eventName: String,
        val priority: Int,
        val scope: HookScope,
        val handler: suspend (Any?) -> Unit,
    )

    private data class RawObserverEntry(
        val token: Long,
        val prefix: String,
        val handler: suspend (eventName: String, payload: Any?, match: HarnessScopeMatch) -> Unit,
    )

    private data class MiddlewareEntry(
        val token: Long,
        val eventName: String,
        val priority: Int,
        val scope: HookScope,
        val middleware: suspend (Any?, suspend (Any?) -> Any?) -> Any?,
    )

    @Suppress("UNCHECKED_CAST")
    fun <P> on(
        key: HarnessEventKey<P, Unit>,
        priority: Int = 100,
        scope: HookScope = HookScope.Global,
        handler: suspend (P) -> Unit,
    ): HarnessDisposable = onRaw(key.name, priority, scope) { payload -> handler(payload as P) }

    fun onRaw(
        eventName: String,
        priority: Int = 100,
        scope: HookScope = HookScope.Global,
        handler: suspend (Any?) -> Unit,
    ): HarnessDisposable {
        val entry = ListenerEntry(seq.incrementAndGet(), eventName, priority, scope, handler)
        listeners.add(entry)
        return HarnessDisposable { listeners.remove(entry) }
    }

    // 前缀被动观察器：按事件名前缀（如 "custom."）接收所有广播事件，供统一信号灯总线转发，不干扰同步监听链。
    fun onRawPrefix(
        prefix: String,
        handler: suspend (eventName: String, payload: Any?, match: HarnessScopeMatch) -> Unit,
    ): HarnessDisposable {
        val entry = RawObserverEntry(seq.incrementAndGet(), prefix, handler)
        rawObservers.add(entry)
        return HarnessDisposable { rawObservers.remove(entry) }
    }

    @Suppress("UNCHECKED_CAST")
    fun <P, R> waterfall(
        key: HarnessEventKey<P, R>,
        priority: Int = 100,
        scope: HookScope = HookScope.Global,
        middleware: suspend (input: P, next: suspend (P) -> R) -> R,
    ): HarnessDisposable {
        val entry = MiddlewareEntry(seq.incrementAndGet(), key.name, priority, scope) { rawInput, rawNext ->
            middleware(rawInput as P) { nextInput -> rawNext(nextInput) as R }
        }
        middlewares.add(entry)
        return HarnessDisposable { middlewares.remove(entry) }
    }

    // 广播通知：按优先级依次通知所有匹配监听器，单监听器异常隔离记账、不阻断后续。
    suspend fun <P> emit(
        key: HarnessEventKey<P, Unit>,
        payload: P,
        match: HarnessScopeMatch = HarnessScopeMatch.GLOBAL,
    ) = emitRaw(key.name, payload, match)

    suspend fun emitRaw(
        eventName: String,
        payload: Any?,
        match: HarnessScopeMatch = HarnessScopeMatch.GLOBAL,
    ) {
        val matched = matchingListeners(eventName, match)
        for (entry in matched) {
            try {
                entry.handler(payload)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                MineLog.w("HarnessEventBus", "emit listener failed for $eventName", t)
            }
        }
        for (observer in rawObservers) {
            if (observer.prefix.isEmpty() || eventName.startsWith(observer.prefix)) {
                try {
                    observer.handler(eventName, payload, match)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    MineLog.w("HarnessEventBus", "raw observer failed for $eventName", t)
                }
            }
        }
    }

    // 顺序串行：按优先级依次执行；监听器抛出异常直接向上冒泡（适合门控/有序管线）。
    suspend fun <P> serial(
        key: HarnessEventKey<P, Unit>,
        payload: P,
        match: HarnessScopeMatch = HarnessScopeMatch.GLOBAL,
    ) {
        for (entry in matchingListeners(key.name, match)) {
            entry.handler(payload)
        }
    }

    // 洋葱中间件：priority 越小越靠外层，支持改写入参、包裹执行、拦截返回值或直接短路。
    @Suppress("UNCHECKED_CAST")
    suspend fun <P, R> waterfall(
        key: HarnessEventKey<P, R>,
        input: P,
        match: HarnessScopeMatch = HarnessScopeMatch.GLOBAL,
        terminal: suspend (P) -> R,
    ): R {
        val chain = middlewares.asSequence()
            .filter { it.eventName == key.name && match.matches(it.scope) }
            .sortedWith(compareBy<MiddlewareEntry> { it.priority }.thenBy { it.token })
            .toList()
        if (chain.isEmpty()) return terminal(input)
        suspend fun invokeAt(index: Int, current: Any?): Any? {
            if (index >= chain.size) return terminal(current as P)
            return chain[index].middleware(current) { nextInput -> invokeAt(index + 1, nextInput) }
        }
        return invokeAt(0, input) as R
    }

    fun clearScope(scope: HookScope) {
        if (scope == HookScope.Global) return
        listeners.removeIf { it.scope == scope }
        middlewares.removeIf { it.scope == scope }
    }

    private fun matchingListeners(eventName: String, match: HarnessScopeMatch): List<ListenerEntry> =
        listeners.asSequence()
            .filter { it.eventName == eventName && match.matches(it.scope) }
            .sortedWith(compareBy<ListenerEntry> { it.priority }.thenBy { it.token })
            .toList()
}
