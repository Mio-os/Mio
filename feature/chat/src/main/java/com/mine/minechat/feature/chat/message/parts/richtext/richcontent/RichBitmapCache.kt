package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.util.concurrent.atomic.AtomicInteger

// 富内容快照位图缓存：把 PNG 解码产物提到组合之外（LazyColumn 回收不丢），字节预算 LRU。
// 缓存键 = PNG 字节内容取样（同图异实例也命中，结构性防串图）；解码在后台 scope 单飞执行，
// 逐出只丢引用不 recycle；账面按 allocationByteCount 计、预算 64 MiB。
internal object RichBitmapCache {

    // 预算 64 MiB：覆盖典型工作集并留增长余量。
    private const val DEFAULT_BUDGET_BYTES = 64 * 1024 * 1024

    // 内容取样键：长度 + 均布 8 点×8 字节，组合期开销极小；bytes 字段不参与 equals。
    private class RasterKey(val bytes: ByteArray) {
        private val len = bytes.size
        private val samples = LongArray(8).also { arr ->
            if (len >= 64) {
                for (i in 0 until 8) {
                    val base = (len - 8) * i / 7
                    var v = 0L
                    for (j in 0 until 8) v = (v shl 8) or (bytes[base + j].toLong() and 0xff)
                    arr[i] = v
                }
            }
        }

        override fun equals(other: Any?): Boolean =
            other is RasterKey && other.len == len && other.samples.contentEquals(samples)

        override fun hashCode(): Int = len * 31 + samples.contentHashCode()
    }

    private val lru = ByteBudgetLru<RasterKey, ImageBitmap>(DEFAULT_BUDGET_BYTES) {
        it.asAndroidBitmap().allocationByteCount
    }

    // 解码作用域：独立于任何组合/页面，页面回收不取消在飞解码。
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val inflightLock = Any()
    private val inflight = HashMap<RasterKey, Deferred<ImageBitmap?>>()

    private val hits = AtomicInteger()
    private val misses = AtomicInteger()
    private val decodes = AtomicInteger()

    // 同步查缓存（组合期调用，零阻塞零 IO）；命中用于首帧直接出图。
    fun peek(bytes: ByteArray?): ImageBitmap? {
        if (bytes == null) return null
        val cached = lru.get(RasterKey(bytes))
        if (cached != null) hits.incrementAndGet() else misses.incrementAndGet()
        return cached
    }

    // 取解码产物：命中直接返回；未命中单飞解码（同键并发只解一次）。在组合协程内 await。
    // 命中/未命中计数唯一入口是 peek，此处不重复计数。
    suspend fun await(bytes: ByteArray): ImageBitmap? {
        val key = RasterKey(bytes)
        lru.get(key)?.let { return it }
        return singleFlight(key).await()
    }

    private fun singleFlight(key: RasterKey): Deferred<ImageBitmap?> {
        synchronized(inflightLock) {
            inflight[key]?.let { return it } // 已在解：搭车，不重复解码
            val task = scope.async {
                val decoded = decode(key.bytes)
                if (decoded != null) {
                    lru.put(key, decoded)
                    decodes.incrementAndGet()
                }
                decoded
            }
            inflight[key] = task
            task.invokeOnCompletion { synchronized(inflightLock) { inflight.remove(key) } }
            return task
        }
    }

    // 解码（后台线程）：失败返 null，显示端走兜白占位不崩。
    private fun decode(bytes: ByteArray): ImageBitmap? = try {
        val start = System.nanoTime()
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        // 标签必须**常量**：带耗时的动态标签会让汇总按唯一标签裂成无数行（RichPerfProbe 按标签聚合）
        com.mine.minechat.feature.chat.message.RichPerfProbe.recordCostNs(
            "位图解码(后台)",
            System.nanoTime() - start,
        )
        bitmap?.asImageBitmap()
    } catch (e: Throwable) {
        com.mine.minechat.core.model.log.MineLog.w(TAG, "位图解码失败（当空，显示端兜占位）", e)
        null
    }

    // 内存压力阶梯挂点（onTrimMemory 经 RichContentMemoryGate 转发）：UI 隐藏即整仓释放；
    // 只清引用不 recycle；RUNNING_CRITICAL 不动（可见期清掉反而导致回滚重解）。
    fun trim() {
        lru.clear()
    }

    // 取证用汇总行（账面占用 / 条数 / 命中回源比 / 逐出 / 拒收）。
    fun statsLine(): String = "位图缓存: 命中=${hits.get()} 未命中=${misses.get()} 解码=${decodes.get()} " +
        "逐出=${lru.evicted} 拒收=${lru.rejected} 账面=${lru.usedBytes / 1024 / 1024}MiB/" +
        "${lru.budgetBytes / 1024 / 1024}MiB 条数=${lru.size} 在飞=${inflight.size}"

    private const val TAG = "RichBitmapCache"
}
