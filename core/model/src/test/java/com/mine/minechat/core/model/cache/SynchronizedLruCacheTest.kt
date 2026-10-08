package com.mine.minechat.core.model.cache

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [SynchronizedLruCache] 的逐出语义单测（纯 JVM，无 Android 依赖）。
 *
 * 断言的是三件承重语义：① 逐出对象 = 最久未用（而不是最久未写入）；② `get` 也算访问
 * （反复读的键保活）；③ 容量上界恒成立。另有并发冒烟：双写者场景下不抛异常、上界不破。
 */
class SynchronizedLruCacheTest {

    @Test
    fun `超容量逐出最久未用：顺序可断言`() {
        val cache = SynchronizedLruCache<String, Int>(3)
        cache.put("a", 1)
        cache.put("b", 2)
        cache.put("c", 3)

        cache.put("d", 4)

        // 逐出的是最久未用的 a，其余原样保留
        assertNull(cache.get("a"), "最少使用的键应被逐出")
        assertEquals(2, cache.get("b"))
        assertEquals(3, cache.get("c"))
        assertEquals(4, cache.get("d"))
        assertEquals(3, cache.size)

        // 再轮一次：此刻最久未用者是 c（b/d/c 中 c 最早被访问），故逐出 c
        cache.get("b")
        cache.put("e", 5)
        assertNull(cache.get("c"), "上一轮后被访问过的键不应先于更旧者被逐出")
        assertEquals(2, cache.get("b"))
        assertEquals(4, cache.get("d"))
        assertEquals(5, cache.get("e"))
        assertEquals(3, cache.size)
    }

    @Test
    fun `get 刷新新鲜度：反复读的键在后续 put 下不被逐出`() {
        val cache = SynchronizedLruCache<String, Int>(3)
        cache.put("hot", 1)
        cache.put("b", 2)
        cache.put("c", 3)

        // 反复读 hot：其新鲜度被推到最近
        repeat(5) { assertEquals(1, cache.get("hot")) }

        cache.put("d", 4)

        assertEquals(1, cache.get("hot"), "反复读的键必须保活")
        assertNull(cache.get("b"), "被 hot 挤到最后的是原本最久未用的 b")
        assertEquals(3, cache.get("c"))
        assertEquals(4, cache.get("d"))
    }

    @Test
    fun `容量为 1 时逐出即上次写入`() {
        val cache = SynchronizedLruCache<String, Int>(1)
        cache.put("a", 1)
        cache.put("b", 2)
        assertNull(cache.get("a"))
        assertEquals(2, cache.get("b"))
        assertEquals(1, cache.size)
    }

    @Test
    fun `容量上界恒成立`() {
        val cache = SynchronizedLruCache<Int, String>(8)
        repeat(1000) { i ->
            cache.put(i, "v$i")
            assertTrue(cache.size <= 8, "第 $i 次写入后 size=${cache.size} 超过上界")
        }
        assertEquals(8, cache.size)
    }

    @Test
    fun `clear 清空且 size 归零`() {
        val cache = SynchronizedLruCache<String, Int>(4)
        cache.put("a", 1)
        cache.put("b", 2)
        assertEquals(2, cache.size)

        cache.clear()

        assertEquals(0, cache.size)
        assertNull(cache.get("a"))
        // 清空后可继续正常使用
        cache.put("c", 3)
        assertEquals(3, cache.get("c"))
        assertEquals(1, cache.size)
    }

    @Test
    fun `maxEntries 非正数抛 IllegalArgumentException`() {
        assertFailsWith<IllegalArgumentException> { SynchronizedLruCache<String, Int>(0) }
        assertFailsWith<IllegalArgumentException> { SynchronizedLruCache<String, Int>(-1) }
    }

    @Test
    fun `并发冒烟：4 线程各 N 次 put+get 无异常且 size 不超过上界`() {
        val maxEntries = 64
        val cache = SynchronizedLruCache<Int, String>(maxEntries)
        val threads = 4
        val perThread = 500
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val errors = CopyOnWriteArrayList<Throwable>()

        repeat(threads) { t ->
            Thread {
                try {
                    start.await()
                    repeat(perThread) { i ->
                        val key = t * perThread + i
                        cache.put(key, "v$key")
                        cache.get(key)
                        // 交叉读其他线程写过的键，制造读写交错
                        cache.get(i % maxEntries)
                    }
                } catch (e: Throwable) {
                    errors += e
                } finally {
                    done.countDown()
                }
            }.start()
        }

        start.countDown()
        assertTrue(done.await(60, TimeUnit.SECONDS), "并发冒烟超时未结束")
        assertTrue(errors.isEmpty(), "并发访问抛异常：$errors")
        assertTrue(cache.size <= maxEntries, "size=${cache.size} 超过上界 $maxEntries")
        assertEquals(maxEntries, cache.size, "写入的键数远超上界，最终应恰好压满")
    }
}