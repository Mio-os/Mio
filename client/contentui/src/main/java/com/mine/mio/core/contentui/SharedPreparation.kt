package com.mine.mio.core.contentui

import com.mine.mio.core.model.cache.WeightedLruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/** One CPU budget for all native content preparation, rather than two workers per cache. */
val ContentPreparationDispatcher = Dispatchers.Default.limitedParallelism(2)

/** Only immutable, cacheable results use shared work. Cancelling one reader does not cancel another. */
class SharedPreparation<K : Any, V : Any>(private val cache: WeightedLruCache<K, V>) {
    private val scope = CoroutineScope(SupervisorJob() + ContentPreparationDispatcher)
    private val pending = HashMap<K, Deferred<V>>()

    suspend fun get(key: K, prepare: suspend () -> V): V {
        cache.get(key)?.let { return it }
        val task = synchronized(pending) {
            pending[key] ?: scope.async(start = CoroutineStart.LAZY) {
                try {
                    cache.get(key) ?: prepare().also { cache.put(key, it) }
                } finally {
                    synchronized(pending) { pending.remove(key) }
                }
            }.also { pending[key] = it }
        }
        task.start()
        return task.await()
    }
}
