package com.mine.mio.core.remote

import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.ServerEvent
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private sealed interface RemoteCacheSlot<out T> {
    data object Unloaded : RemoteCacheSlot<Nothing>
    data class Loaded<T>(val value: T) : RemoteCacheSlot<T>
}

/**
 * 可选的 L2 磁盘 SWR 槽位回调：支持 0ms 读盘注水与成功拉取后异步回写。
 */
internal interface SwrDiskSlot<T> {
    fun readCached(): T?
    fun writeCached(value: T)
}

/**
 * 节点生命周期内热缓存 + 可选 L2 磁盘 SWR + SSE 失效后台静默刷新流：
 * - 命中内存或 L2 磁盘缓存时，新订阅者 0ms 同步吐出首帧，同时按需后台静默校对；
 * - 未命中时触发单飞拉取（不发射假空值），回包后广播给所有订阅者并异步回写 L2；
 * - 收到对应 scope / ALL 的 Invalidate 事件后在后台静默刷新并原地更新 StateFlow；
 * - 支持显式 [cancel]（供 [RemoteFlowRegistry] LRU 淘汰释放协程）以及随 `ServerEventStream.close()` 全量释放。
 */
internal class RemoteCachedFlow<T>(
    private val stream: ServerEventStream,
    private val scopeKeys: Set<String>,
    private val diskSlot: SwrDiskSlot<T>? = null,
    private val loader: suspend () -> T,
) : Flow<T> {
    private val slot = MutableStateFlow<RemoteCacheSlot<T>>(RemoteCacheSlot.Unloaded)
    private val refreshLock = Mutex()
    private val refreshSignal = Channel<Unit>(Channel.CONFLATED)
    private val watching = AtomicBoolean(false)
    private val hydratedFromDisk = AtomicBoolean(false)
    private val revalidatedOnce = AtomicBoolean(false)
    private val jobsLock = Any()
    private var refreshJob: Job? = null
    private var sseJob: Job? = null

    init {
        hydrateFromDiskIfNeeded()
    }

    fun currentOrNull(): T? = (slot.value as? RemoteCacheSlot.Loaded<T>)?.value

    private fun hydrateFromDiskIfNeeded() {
        val disk = diskSlot ?: return
        if (!hydratedFromDisk.compareAndSet(false, true)) return
        val cached = runCatching { disk.readCached() }.getOrNull() ?: return
        if (slot.value is RemoteCacheSlot.Unloaded) {
            slot.value = RemoteCacheSlot.Loaded(cached)
        }
    }

    fun prewarm() {
        hydrateFromDiskIfNeeded()
        ensureWatching()
        if (slot.value is RemoteCacheSlot.Unloaded || revalidatedOnce.compareAndSet(false, true)) {
            refreshSignal.trySend(Unit)
        }
    }

    private fun ensureWatching() {
        if (!watching.compareAndSet(false, true)) return
        synchronized(jobsLock) {
            refreshJob = stream.scope.launch {
                for (ignored in refreshSignal) {
                    refresh()
                }
            }
            sseJob = stream.scope.launch {
                stream.events
                    .filter { env ->
                        val ev = env.event
                        ev is ServerEvent.Invalidate && (ev.scope in scopeKeys || ev.scope == InvalidateScopes.ALL)
                    }
                    .collect { refreshSignal.trySend(Unit) }
            }
        }
    }

    internal suspend fun refreshNow() = refresh()

    private suspend fun refresh() {
        refreshLock.withLock {
            runCatching { loader() }.onSuccess { value ->
                revalidatedOnce.set(true)
                val prev = (slot.value as? RemoteCacheSlot.Loaded<T>)?.value
                val disk = diskSlot
                if (disk != null && prev != value) {
                    runCatching { disk.writeCached(value) }
                }
                slot.value = RemoteCacheSlot.Loaded(value)
            }
        }
    }

    fun cancel() {
        synchronized(jobsLock) {
            refreshJob?.cancel()
            sseJob?.cancel()
            refreshJob = null
            sseJob = null
        }
        watching.set(false)
    }

    override suspend fun collect(collector: FlowCollector<T>) {
        hydrateFromDiskIfNeeded()
        ensureWatching()
        if (slot.value is RemoteCacheSlot.Unloaded || revalidatedOnce.compareAndSet(false, true)) {
            refreshSignal.trySend(Unit)
        }
        slot.collect { current ->
            if (current is RemoteCacheSlot.Loaded<T>) {
                collector.emit(current.value)
            }
        }
    }
}

internal fun <T> remoteObservedFlow(
    stream: ServerEventStream,
    vararg scopeKeys: String,
    diskSlot: SwrDiskSlot<T>? = null,
    loader: suspend () -> T,
): RemoteCachedFlow<T> = RemoteCachedFlow(stream, scopeKeys.toSet(), diskSlot, loader)

/**
 * 远端流单点复用注册表（禁止在带参 Repository 方法内裸建无缓存 `remoteObservedFlow`）：
 * - 同一节点同一查询键恒返回同一个 [RemoteCachedFlow]，消除导航往返冷 HTTP 与协程泄漏；
 * - 超过 [maxEntries] 时按访问序 LRU 淘汰并主动调用 [RemoteCachedFlow.cancel] 释放 SSE 监听协程；
 * - 节点关闭时统一 [clear]。
 */
internal class RemoteFlowRegistry(
    private val stream: ServerEventStream,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private val lock = Any()
    private val flows = object : LinkedHashMap<String, RemoteCachedFlow<*>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RemoteCachedFlow<*>>?): Boolean {
            val evict = size > maxEntries
            if (evict) eldest?.value?.cancel()
            return evict
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> getOrCreate(
        key: String,
        vararg scopeKeys: String,
        diskSlot: SwrDiskSlot<T>? = null,
        loader: suspend () -> T,
    ): RemoteCachedFlow<T> = synchronized(lock) {
        (flows[key] as? RemoteCachedFlow<T>) ?: RemoteCachedFlow(stream, scopeKeys.toSet(), diskSlot, loader).also {
            flows[key] = it
        }
    }

    fun size(): Int = synchronized(lock) { flows.size }

    fun clear() {
        synchronized(lock) {
            flows.values.forEach { it.cancel() }
            flows.clear()
        }
    }

    private companion object {
        const val DEFAULT_MAX_ENTRIES = 64
    }
}
