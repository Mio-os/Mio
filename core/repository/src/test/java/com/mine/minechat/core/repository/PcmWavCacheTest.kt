package com.mine.minechat.core.repository

import com.mine.minechat.core.model.Pcm16Format
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PcmWavCacheTest {
    @TempDir lateinit var root: File
    private val format = Pcm16Format(24_000, 1)

    @Test
    fun `正常结束发布 WAV 并逐块回读 PCM`() = runBlocking {
        val cache = PcmWavCache(root)
        val chunks = listOf(byteArrayOf(1, 2), byteArrayOf(3, 4))
        assertEquals(chunks, cache.write("x.wav", format, flowOf(*chunks.toTypedArray())).toList())
        val read = cache.read("x.wav", format)!!.toList().flatMap(ByteArray::toList)
        assertEquals(listOf<Byte>(1, 2, 3, 4), read)
        assertEquals(listOf("x.wav"), root.list()!!.toList())
    }

    @Test
    fun `已经交出首块后取消仍然清理未完成缓存`() = runBlocking {
        val cache = PcmWavCache(root)
        val delivered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val job = launch {
            cache.write("x.wav", format, flow {
                emit(byteArrayOf(1, 2))
                finish.await()
            }).collect { delivered.complete(Unit) }
        }
        delivered.await()
        assertNull(cache.read("x.wav", format))
        job.cancelAndJoin()
        assertTrue(root.list()!!.isEmpty())
    }
}
