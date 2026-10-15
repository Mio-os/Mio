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

/**
 * **富内容快照位图缓存**（T17 第三步，2026-10-12）。
 *
 * ## 治什么
 * `RichContentSnapshotStore` 只缓存 **PNG 字节**；解码产物此前只活在 `remember(bytes)` 里——
 * `LazyColumn` 回收离屏 item 即随组合销毁 ⇒ **回滚重进必重解**。真机实测：7 次滚回 = 7 次解码，
 * 单次 40.0–44.6 ms（均值 42.2 ms），且与 120 Hz 上 41.5 ms 的卡顿帧**耗时几乎相等**
 * （120 Hz 预算 8.3 ms ⇒ 一次解码掉 5 帧）。本类把解码产物提到**组合之外**并设字节预算。
 *
 * ## 缓存键 = **PNG 字节数组的引用身份**，而非 spec 参数
 * 这是本类最关键的设计决定，理由是**正确性**：
 *  - `SnapshotFace` 的「粘性面」会**在新代次待渲期继续显示上一版 payload**（`sticky.payload`），
 *    而此时 `spec` 已是**新 revision**——若拿 `spec.revision` 当键，就会把**旧位图**存进**新键**下，
 *    下次新内容渲染时命中它 = **串图**（外部评审明确点名的风险）。
 *  - 字节数组身份**天然携带全部生成参数**（内容版本 + 尺寸 + 主题 + 渲染器版本——PNG 本就是它们的
 *    产物），且**不同内容必不同实例** ⇒ 结构上不可能串图，比"把参数拼进键"更强。
 *  - 键 = **内容取样**（[RasterKey]，夜九 2026-10-15）：同图异实例（换版本重渲/快照重读）同样命中，
 *    不再依赖数组身份稳定。前提（不可破坏）仍成立：**PNG 字节写入后不得原地改写**（取样键无法
 *    感知原地变更）。现有两处产出（`RichBitmapCapture.encodePng` 新建数组 / `SnapshotStore` 的
 *    `file.readBytes()`）均为一次性新建、此后只读。
 *
 * ## 线程与并发（外部评审要求）
 *  - **解码不出现在主线程**：解码在 [scope]（`Dispatchers.Default`）内执行，组合只 `await`；
 *  - **同键单飞**：并发请求同一字节数组时复用同一个 [Deferred]，不重复解码；
 *  - **取消不误伤**：任务挂在 [scope] 上而非调用方协程 ⇒ 组合被回收**不会取消**已发出的解码，
 *    结果照常入缓存（否则滚回来又要重解，等于白做）；
 *  - **不 recycle**：逐出**只丢引用**——位图可能仍被 Compose 绘制节点持有，手动回收会崩绘制。
 *
 * ## 预算口径（外部评审要求区分）
 * 账面按 [ImageBitmap] 底层位图 `allocationByteCount`（ARGB_8888 = 宽×高×4）计。**账面 ≠ 进程实际内存**：
 * 被逐出的位图若仍被绘制节点持有，其内存不会立刻归还——故验收须同时看两者，不能只看账面。
 * [budgetBytes] = 64 MiB（T17 压测后由 32 MiB 上调，2026-10-13 外部评审裁决）。
 */
internal object RichBitmapCache {

    /**
     * 预算 64 MiB（T17 压测后由 32 MiB 上调，2026-10-13 外部评审裁决）：
     * 实测工作集 = 大卡×2（各 16 MiB）+ 小卡 ≈ 11 MiB ≈ **43 MiB**，32 MiB 必然抖动
     * （实测逐出 7 次、命中仅 3/12）；64 MiB 覆盖工作集并留增长余量。
     * **只改容量、不动策略**——当时的问题是「容量低于访问局部性峰值」，不是算法问题。
     */
    private const val DEFAULT_BUDGET_BYTES = 64 * 1024 * 1024

    /**
     * **内容取样键**（治C 收尾 2026-10-15 夜九，换版本真机帧序定罪）：原以 `ByteArray` 身份作键 ⇒
     * 同一张图换了数组实例（换版本重渲/快照重读 bytes）即未命中 ⇒ 卡片走「中性面 684 → 解码 →
     * +2964 增量被容器当动画播 ~700ms」（曲线：11988 →(700ms)→ 14952 定罪）。取样 = 长度 +
     * 均布 8 点×8 字节，组合期 <0.1ms；碰撞概率实用为零（长度 + 64 位取样组合）。[bytes] 字段
     * **不参与 equals**（仅供解码取字节）。
     */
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

    /** 解码作用域：独立于任何组合/页面 ⇒ 页面回收不取消在飞解码（见类 KDoc「取消不误伤」）。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val inflightLock = Any()
    private val inflight = HashMap<RasterKey, Deferred<ImageBitmap?>>()

    private val hits = AtomicInteger()
    private val misses = AtomicInteger()
    private val decodes = AtomicInteger()

    /**
     * 同步查缓存（组合期调用，零阻塞零 IO）。命中即返回，用于**首帧直接出图**（避免先占位再替换的闪）。
     */
    fun peek(bytes: ByteArray?): ImageBitmap? {
        if (bytes == null) return null
        val cached = lru.get(RasterKey(bytes))
        if (cached != null) hits.incrementAndGet() else misses.incrementAndGet()
        return cached
    }

    /**
     * 取解码产物：命中直接返回；未命中则**单飞解码**（同键并发只解一次）。
     * 应在组合协程内调用（`await` 挂起，不阻塞主线程）。
     *
     * ⚠ 此处**不再计命中/未命中**——计数唯一入口是 [peek]（组合期），否则未命中路径会被
     * 「peek 记一次 + await 记一次」重复计入，验收数字失真。
     */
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

    /**
     * 解码（后台线程）。失败返 null ⇒ 显示端走既有「兜白」占位（**不崩**，与 T17「单图超预算仍正常显示」同旨）。
     * TODO(debug) 结案后收敛：耗时打点用于 T17 验收取证。
     */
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

    /**
     * 内存压力阶梯挂点（app 壳 `onTrimMemory` 经 [RichContentMemoryGate] 转发）：
     * UI 隐藏（≥20）即整仓释放——后台化后缓存无即时价值，且全部可再生（从 PNG 重解）。
     * ⚠ 只清引用不 recycle（见类 KDoc）；RUNNING_CRITICAL(15) 不动：可见期清掉反而导致回滚重解。
     */
    fun trim() {
        lru.clear()
    }

    /** 取证用汇总行（真机验收：账面占用 / 条数 / 命中回源比 / 逐出 / 拒收）。 */
    fun statsLine(): String = "位图缓存: 命中=${hits.get()} 未命中=${misses.get()} 解码=${decodes.get()} " +
        "逐出=${lru.evicted} 拒收=${lru.rejected} 账面=${lru.usedBytes / 1024 / 1024}MiB/" +
        "${lru.budgetBytes / 1024 / 1024}MiB 条数=${lru.size} 在飞=${inflight.size}"

    private const val TAG = "RichBitmapCache"
}
