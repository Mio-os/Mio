package com.mine.mio.core.runtime

import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.generation.VideoPhase
import com.mine.mio.core.domain.generation.VideoTask
import com.mine.mio.core.domain.repository.MediaImageDeleted
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PluginMediaFilesTest {
    @Test fun `大视频摘要与分片流式读取不受Base64上限影响`() = runBlocking {
        val file = Files.createTempFile("plugin-video", ".mp4").toFile()
        try {
            val data = ByteArray(17 * 1024 * 1024) { (it % 251).toByte() }
            file.writeBytes(data)
            val api = PluginMediaApiImpl(PluginMediaApiImplTest.FakeMediaRepository(false, file), FakeVideos(file))
            val reference = "mio-video://v1/clip"
            val info = api.fileInfo(reference)
            assertEquals(data.size.toLong(), info.sizeBytes)
            assertEquals(hash("MD5", data), info.md5)
            assertEquals(hash("SHA-1", data), info.sha1)
            assertEquals(hash("MD5", data.copyOf(10_002_432)), info.md5First10m)
            val start = 7_000_013L
            val length = 111_119L
            val expected = data.copyOfRange(start.toInt(), (start + length).toInt())
            assertEquals(hash("MD5", expected), api.fileDigest(reference, start, length))
            val output = ByteArrayOutputStream()
            val body = api.openBody(reference, start, length)
            body.writeTo(output)
            assertEquals(length, body.length)
            assertArrayEquals(expected, output.toByteArray())
            assertTrue(runCatching { api.videoToBase64(reference) }.exceptionOrNull() is IllegalArgumentException)
        } finally { file.delete() }
    }

    @Test fun `媒体读取按作品记录拒绝文件路径已删图和越界分片`() = runBlocking {
        val file = Files.createTempFile("plugin-image", ".png").toFile()
        try {
            file.writeBytes(byteArrayOf(1, 2, 3))
            val api = PluginMediaApiImpl(PluginMediaApiImplTest.FakeMediaRepository(false, file), FakeVideos(file))
            assertEquals(3L, api.fileInfo("mio-image://v1/image").sizeBytes)
            assertTrue(runCatching { api.fileInfo(file.toURI().toString()) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { api.fileInfo("mio-image://v1/deleted") }.exceptionOrNull() is MediaImageDeleted)
            for ((offset, length) in listOf(-1L to 2L, 2L to 2L, 1L to Long.MAX_VALUE)) {
                assertTrue(runCatching { api.openBody("mio-video://v1/clip", offset, length) }.exceptionOrNull() is IllegalArgumentException)
            }
            assertTrue(runCatching { api.fileInfo("mio-video://v1/missing") }.exceptionOrNull() is IllegalArgumentException)
        } finally { file.delete() }
    }

    private fun hash(algorithm: String, bytes: ByteArray) = MessageDigest.getInstance(algorithm).digest(bytes)
        .joinToString("") { "%02x".format(it) }

    private class FakeVideos(private val file: File) : VideoGenerationService {
        private val task = VideoTask("clip", "session:s", "clip", "profile", VideoPhase.DONE, "", 0, 0)
        override val tasks = flowOf(listOf(task))
        override fun observe(id: String) = flowOf(task.takeIf { it.id == id })
        override suspend fun submit(profileId: String, prompt: String, owner: String, operation: String) = error("unused")
        override suspend fun find(id: String, owner: String) = task.takeIf { it.id == id && it.owner == owner }
        override suspend fun stopTracking(id: String) = Unit
        override suspend fun resume(id: String) = Unit
        override suspend fun removeWork(id: String) = Unit
        override fun file(task: VideoTask) = file
    }
}
