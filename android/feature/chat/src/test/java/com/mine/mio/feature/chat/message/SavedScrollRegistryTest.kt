package com.mine.mio.feature.chat.message

import com.mine.mio.feature.chat.viewstate.SavedScroll
import com.mine.mio.feature.chat.viewstate.SavedScrollRegistry
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// [SavedScrollRegistry] 单测：冷启动 seed、只落盘最后所在会话、尾随去抖、切走取消在飞写、空槽位不落盘、同值不重开窗。
// 磁盘口以 lambda 注入，可纯 JVM 测试；去抖用真实时钟（30ms）。
class SavedScrollRegistryTest {

    // 落盘流水（每方法新实例，天然隔离）
    private val writes = mutableListOf<Pair<String, SavedScroll>>()

    private fun registry(
        scope: CoroutineScope,
        seeded: Pair<String, SavedScroll>? = null,
    ) = SavedScrollRegistry(
        readLastScroll = { seeded },
        writeLastScroll = { sid, scroll -> writes += sid to scroll },
        scope = scope,
        debounceMillis = DEBOUNCE,
    )

    @Test
    fun `构造期把上次位置读进内存表作为冷启动初值`() {
        runBlocking {
            val r = registry(this, seeded = "s1" to SavedScroll("m7", 30))
            assertEquals(SavedScroll("m7", 30), r["s1"], "首帧组合前就要能命中，否则恢复校验拿不到值被钉底")
            assertNull(r["s2"], "未记录过的会话应为 null（调用方按「无记忆 → 收敛钉底」处理）")
        }
    }

    @Test
    fun `只落盘当前所在会话且内存表仍全量`() {
        runBlocking {
            val r = registry(this)
            r.switchTo("s1")
            r["s1"] = SavedScroll("m1", 10)
            delay(WAIT)
            assertEquals(listOf("s1" to SavedScroll("m1", 10)), writes)

            // 切到 s2 后：s1 的后续变化只进内存，不再落盘（磁盘语义 = 最后**所在**会话）
            r.switchTo("s2")
            r["s1"] = SavedScroll("m2", 20)
            r["s2"] = SavedScroll("m3", 30)
            delay(WAIT)
            assertEquals(2, writes.size, "s1 的迟到变化不得再落盘")
            assertEquals("s2" to SavedScroll("m3", 30), writes.last())
            assertEquals(SavedScroll("m2", 20), r["s1"], "内存表仍全量记录（进程内切回该会话照样恢复）")
        }
    }

    @Test
    fun `连续写入被尾随去抖合并为一笔且取末位值`() {
        runBlocking {
            val r = registry(this)
            r.switchTo("s1")
            r["s1"] = SavedScroll("m1", 10)
            r["s1"] = SavedScroll("m2", 20)
            r["s1"] = SavedScroll("m3", 30)
            delay(WAIT)
            assertEquals(listOf("s1" to SavedScroll("m3", 30)), writes, "甩动过程不写盘，只落停手处那一笔")
        }
    }

    @Test
    fun `删除会话会丢弃内存位置并取消在飞写`() {
        runBlocking {
            val r = registry(this)
            r.switchTo("s1")
            r["s1"] = SavedScroll("m4", 40)
            r.remove("s1")
            assertNull(r["s1"])
            delay(WAIT)
            assertTrue(writes.isEmpty(), "删除后不得再把该会话位置写盘")
        }
    }

    @Test
    fun `切走取消在飞写`() {
        runBlocking {
            val r = registry(this)
            r.switchTo("s1")
            r["s1"] = SavedScroll("m1", 10)
            r.switchTo("s2") // 去抖窗口内切走
            delay(WAIT)
            assertTrue(writes.isEmpty(), "不取消则旧会话的迟到写会顶掉「最后所在会话」")
        }
    }

    @Test
    fun `新聊天空槽位不落盘但仍进内存表`() {
        runBlocking {
            val r = registry(this)
            r.switchTo(null) // 新聊天：当前会话为 null，而记录侧的键是 ""（sessionId.orEmpty()）
            r[""] = SavedScroll("m1", 10)
            delay(WAIT)
            assertTrue(writes.isEmpty(), "空槽位永不落盘（无会话可记）")
            assertEquals(SavedScroll("m1", 10), r[""], "进程内仍记着，首发建会话前切走再切回不跳")
        }
    }

    @Test
    fun `同值重写不重开去抖窗口`() {
        runBlocking {
            val r = registry(this)
            r.switchTo("s1")
            r["s1"] = SavedScroll("m1", 10)
            delay(WAIT)
            r["s1"] = SavedScroll("m1", 10) // 布局每帧都可能推同一个位置
            delay(WAIT)
            assertEquals(1, writes.size, "同值发射若重开窗，去抖会被无限推迟、永远等不到停手那一刻")
        }
    }

    @Test
    fun `锚 id 解析到时间线下标`() {
        val messages = listOf(message("m1"), message("m2"), message("m3"))
        assertEquals(1, SavedScroll("m2", 10).dataIndexOf(messages))
        assertEquals(0, SavedScroll("m1", 0).dataIndexOf(messages))
    }

    @Test
    fun `哨兵与失效锚解析为 null`() {
        val messages = listOf(message("m1"))
        assertNull(SavedScroll.Bottom.dataIndexOf(messages), "哨兵 = 贴底，调用方按原点处理")
        assertNull(SavedScroll("gone", 0).dataIndexOf(messages), "锚失效（窗口漂移）= 无记忆，回落原点")
        assertNull(SavedScroll.Bottom.dataIndexOf(emptyList()))
    }

    private fun message(id: String) = ChatMessage(id, ChatRole.User, listOf(ChatMessagePart.Text("x")))

    private companion object {
        const val DEBOUNCE = 30L
        const val WAIT = DEBOUNCE * 5
    }
}
