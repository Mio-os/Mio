package com.mine.mio.core.remote

import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.ServerEvent
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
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
 * - `revalidatedOnce` 仅在拉取成功后置位，偶发网络/启动抖动失败后下次重进仍会自动重试，且强制输出 `MineLog.w` 诊断日志；
 * - 收到对应 scope / ALL 的 Invalidate 事件后在后台静默刷新并原地更新 StateFlow；
 * - 记录活跃订阅计数供 [RemoteFlowRegistry] 仅淘汰空闲槽位，绝不强杀正在展示页面的流。
 */
internal class RemoteCachedFlow<T>(
    private val stream: ServerEventStream,
    private val scopeKeys: Set<String>,
    private val diskSlot: SwrDiskSlot<T>? = null,
    private val loader: suspend () -> T,
) : Flow<T> {
    private val slot = MutableStateFlow<RemoteCacheSlot<T>>(RemoteCacheSlot.Unloaded)
    private val slotLock = Any()
    private val localUpdateSeq = AtomicLong(0L)
    private val refreshLock = Mutex()
    private val refreshSignal = Channel<Unit>(Channel.CONFLATED)
    private val watching = AtomicBoolean(false)
    private val hydratedFromDisk = AtomicBoolean(false)
    private val revalidatedOnce = AtomicBoolean(false)
    private val activeCollectors = AtomicInteger(0)
    private val jobsLock = Any()
    private var refreshJob: Job? = null
    private var sseJob: Job? = null

    init {
        hydrateFromDiskIfNeeded()
    }

    fun currentOrNull(): T? = (slot.value as? RemoteCacheSlot.Loaded<T>)?.value

    internal fun hasActiveCollectors(): Boolean = activeCollectors.get() > 0

    internal fun matchesScope(scope: String): Boolean =
        scope == InvalidateScopes.ALL || scope in scopeKeys

    internal fun updateLocal(value: T) {
        synchronized(slotLock) {
            localUpdateSeq.incrementAndGet()
            val prev = (slot.value as? RemoteCacheSlot.Loaded<T>)?.value
            val disk = diskSlot
            if (disk != null && prev != value) {
                writeDiskSafe(disk, value, "updateLocal")
            }
            slot.value = RemoteCacheSlot.Loaded(value)
        }
    }

    private fun hydrateFromDiskIfNeeded() {
        val disk = diskSlot ?: return
        if (!hydratedFromDisk.compareAndSet(false, true)) return
        val cached = try {
            disk.readCached()
        } catch (c: CancellationException) {
            throw c
        } catch (err: Throwable) {
            MineLog.w(TAG, "读取 L2 磁盘 SWR 缓存失败 (scopes=$scopeKeys): ${err.javaClass.simpleName}: ${err.message}")
            null
        } ?: return
        synchronized(slotLock) {
            if (slot.value is RemoteCacheSlot.Unloaded) {
                slot.value = RemoteCacheSlot.Loaded(cached)
            }
        }
    }

    private fun writeDiskSafe(disk: SwrDiskSlot<T>, value: T, op: String) {
        try {
            disk.writeCached(value)
        } catch (c: CancellationException) {
            throw c
        } catch (err: Throwable) {
            MineLog.w(TAG, "回写 L2 磁盘 SWR 缓存失败 (op=$op, scopes=$scopeKeys): ${err.javaClass.simpleName}: ${err.message}")
        }
    }

    fun prewarm() {
        hydrateFromDiskIfNeeded()
        ensureWatching()
        if (slot.value is RemoteCacheSlot.Unloaded || !revalidatedOnce.get()) {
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
            try {
                val seqBefore = localUpdateSeq.get()
                val value = loader()
                revalidatedOnce.set(true)
                synchronized(slotLock) {
                    // 若 loader 期间有并发 updateLocal 落地新状态，绝不用陈旧 loader 返回值回滚 slot 或 L2 SWR 磁盘
                    if (localUpdateSeq.get() == seqBefore) {
                        val prev = (slot.value as? RemoteCacheSlot.Loaded<T>)?.value
                        val disk = diskSlot
                        if (disk != null && prev != value) {
                            writeDiskSafe(disk, value, "refresh")
                        }
                        slot.value = RemoteCacheSlot.Loaded(value)
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (err: Throwable) {
                MineLog.w(
                    TAG,
                    "刷新远端流失败 (scopes=$scopeKeys): ${err.javaClass.simpleName}: ${err.message}",
                )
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
        activeCollectors.incrementAndGet()
        try {
            hydrateFromDiskIfNeeded()
            ensureWatching()
            if (slot.value is RemoteCacheSlot.Unloaded || !revalidatedOnce.get()) {
                refreshSignal.trySend(Unit)
            }
            slot.collect { current ->
                if (current is RemoteCacheSlot.Loaded<T>) {
                    collector.emit(current.value)
                }
            }
        } finally {
            activeCollectors.decrementAndGet()
        }
    }

    private companion object {
        const val TAG = "RemoteCachedFlow"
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
 * - 超过 [maxEntries] 时仅按访问序 LRU 淘汰空闲条目并调用 [RemoteCachedFlow.cancel] 释放 SSE 监听协程，绝不强杀仍有活跃订阅者的流；
 * - 支持按 [refreshByScope] 主动刷新所有已加载/活跃条目，写操作后零等待生效；
 * - 节点关闭时统一 [clear]。
 */
internal class RemoteFlowRegistry(
    private val stream: ServerEventStream,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private val lock = Any()
    private val flows = LinkedHashMap<String, RemoteCachedFlow<*>>(32, 0.75f, true)

    @Suppress("UNCHECKED_CAST")
    fun <T> getOrCreate(
        key: String,
        vararg scopeKeys: String,
        diskSlot: SwrDiskSlot<T>? = null,
        loader: suspend () -> T,
    ): RemoteCachedFlow<T> {
        val evicted = mutableListOf<RemoteCachedFlow<*>>()
        val target = synchronized(lock) {
            (flows[key] as? RemoteCachedFlow<T>) ?: RemoteCachedFlow(stream, scopeKeys.toSet(), diskSlot, loader).also {
                flows[key] = it
                evictIdleOverflowLocked(evicted)
            }
        }
        evicted.forEach { it.cancel() }
        return target
    }

    suspend fun refreshByScope(scope: String) {
        val targets = synchronized(lock) {
            flows.values.filter { flow ->
                flow.matchesScope(scope) && (flow.hasActiveCollectors() || flow.currentOrNull() != null)
            }
        }
        targets.forEach { it.refreshNow() }
    }

    fun size(): Int = synchronized(lock) { flows.size }

    fun clear() {
        val all = synchronized(lock) {
            flows.values.toList().also { flows.clear() }
        }
        all.forEach { it.cancel() }
    }

    private fun evictIdleOverflowLocked(evicted: MutableList<RemoteCachedFlow<*>>) {
        if (flows.size <= maxEntries) return
        val iter = flows.entries.iterator()
        while (flows.size > maxEntries && iter.hasNext()) {
            val entry = iter.next()
            if (!entry.value.hasActiveCollectors()) {
                iter.remove()
                evicted += entry.value
            }
        }
    }

    private companion object {
        const val DEFAULT_MAX_ENTRIES = 64
    }
}
