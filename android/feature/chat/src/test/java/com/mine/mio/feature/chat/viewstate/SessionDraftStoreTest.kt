package com.mine.mio.feature.chat.viewstate

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionDraftStoreTest {

    @Test
    fun `seeds from disk and debounces writes until idle or flushed`() = runTest {
        val disk = linkedMapOf("s0" to "已有草稿")
        val store = SessionDraftStore(
            readAll = { disk.toMap() },
            write = { k, v -> disk[k] = v },
            delete = { k -> disk.remove(k) },
            clearDisk = { disk.clear() },
            scope = backgroundScope,
            debounceMillis = 300L,
        )

        assertEquals("已有草稿", store["s0"])

        store.set("s1", "你")
        advanceTimeBy(150L)
        assertNull(disk["s1"])

        store.set("s1", "你好世界")
        advanceTimeBy(299L)
        assertNull(disk["s1"])

        advanceTimeBy(1L)
        runCurrent()
        assertEquals("你好世界", disk["s1"])

        // 未满去抖窗口时 flush 立即落盘
        store.set("s2", "待补写")
        assertNull(disk["s2"])
        store.flush("s2")
        assertEquals("待补写", disk["s2"])
    }

    @Test
    fun `clearing blank draft or removing session deletes persisted entry immediately`() = runTest {
        val disk = linkedMapOf("s1" to "草稿一", "s2" to "草稿二")
        val store = SessionDraftStore(
            readAll = { disk.toMap() },
            write = { k, v -> disk[k] = v },
            delete = { k -> disk.remove(k) },
            clearDisk = { disk.clear() },
            scope = backgroundScope,
            debounceMillis = 300L,
        )

        store.set("s1", "   ")
        assertEquals("", store["s1"])
        assertNull(disk["s1"])

        assertFalse(store.remove("s2", "不匹配"))
        assertEquals("草稿二", disk["s2"])

        assertTrue(store.remove("s2", "草稿二"))
        assertNull(store["s2"])
        assertNull(disk["s2"])

        store.set("s3", "第三条")
        store.flush()
        store.clearAll()
        assertTrue(disk.isEmpty())
        assertNull(store["s3"])
    }
}
