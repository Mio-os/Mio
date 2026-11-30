package com.mine.mio.core.domain.harness

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

// 类型安全的服务槽键：跨模块按 Key 注册与等待就绪，消除构造期循环依赖与可变 var 补丁。
data class ServiceKey<T : Any>(val name: String)

// 拓扑就绪服务注册表：支持动态提供/撤回服务，并在全部前置依赖就绪时自动激活观察者、依赖撤回时自动回收。
class HarnessServiceRegistry {
    private val lock = Any()
    private val entries = ConcurrentHashMap<ServiceKey<*>, ServiceEntry>()
    private val watchers = CopyOnWriteArrayList<ReadyWatcher>()

    private class ServiceEntry(val value: Any)

    private class ReadyWatcher(
        val required: Set<ServiceKey<*>>,
        val onReady: () -> HarnessDisposable,
    ) {
        val disposed = AtomicBoolean(false)
        var activeHandle: HarnessDisposable? = null
    }

    fun <T : Any> provide(key: ServiceKey<T>, service: T): HarnessDisposable {
        val entry = ServiceEntry(service)
        val toActivate = mutableListOf<ReadyWatcher>()
        val toRecycle = mutableListOf<HarnessDisposable>()
        synchronized(lock) {
            val previous = entries.put(key, entry)
            if (previous != null) {
                // 替换服务实例时，先回收依赖旧实例的订阅者，随后按新实例重新激活。
                for (watcher in watchers) {
                    if (!watcher.disposed.get() && key in watcher.required) {
                        watcher.activeHandle?.let { toRecycle += it }
                        watcher.activeHandle = null
                    }
                }
            }
            for (watcher in watchers) {
                if (!watcher.disposed.get() && watcher.activeHandle == null && isSatisfiedLocked(watcher.required)) {
                    toActivate += watcher
                }
            }
        }
        toRecycle.forEach { it.dispose() }
        activateWatchers(toActivate)

        val retracted = AtomicBoolean(false)
        return HarnessDisposable {
            if (!retracted.compareAndSet(false, true)) return@HarnessDisposable
            val handlesToDispose = mutableListOf<HarnessDisposable>()
            synchronized(lock) {
                if (entries[key] !== entry) return@HarnessDisposable
                entries.remove(key)
                for (watcher in watchers) {
                    if (key in watcher.required) {
                        watcher.activeHandle?.let { handlesToDispose += it }
                        watcher.activeHandle = null
                    }
                }
            }
            handlesToDispose.forEach { it.dispose() }
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> getOrNull(key: ServiceKey<T>): T? = entries[key]?.value as? T

    fun <T : Any> require(key: ServiceKey<T>): T =
        requireNotNull(getOrNull(key)) { "Harness service not provided: ${key.name}" }

    fun contains(key: ServiceKey<*>): Boolean = entries.containsKey(key)

    // 当 required 中全部服务就绪时触发 onReady；任意一项撤回时自动 dispose 其返回句柄并在重新就绪后再次激活。
    fun whenReady(
        required: Collection<ServiceKey<*>>,
        onReady: () -> HarnessDisposable,
    ): HarnessDisposable {
        val watcher = ReadyWatcher(required.toSet(), onReady)
        val shouldActivateNow: Boolean
        synchronized(lock) {
            watchers.add(watcher)
            shouldActivateNow = isSatisfiedLocked(watcher.required)
        }
        if (shouldActivateNow) {
            activateWatchers(listOf(watcher))
        }
        return HarnessDisposable {
            if (!watcher.disposed.compareAndSet(false, true)) return@HarnessDisposable
            val handle = synchronized(lock) {
                watchers.remove(watcher)
                watcher.activeHandle.also { watcher.activeHandle = null }
            }
            handle?.dispose()
        }
    }

    private fun isSatisfiedLocked(required: Set<ServiceKey<*>>): Boolean =
        required.all { entries.containsKey(it) }

    private fun activateWatchers(targets: List<ReadyWatcher>) {
        for (watcher in targets) {
            if (watcher.disposed.get()) continue
            val handle = watcher.onReady()
            var disposeImmediately = false
            synchronized(lock) {
                if (watcher.disposed.get() || !isSatisfiedLocked(watcher.required) || watcher.activeHandle != null) {
                    disposeImmediately = true
                } else {
                    watcher.activeHandle = handle
                }
            }
            if (disposeImmediately) {
                handle.dispose()
            }
        }
    }
}
