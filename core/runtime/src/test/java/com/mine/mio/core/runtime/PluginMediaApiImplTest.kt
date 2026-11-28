package com.mine.mio.core.runtime

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.repository.GalleryImageStorage
import com.mine.mio.core.domain.repository.MediaImageDeleted
import com.mine.mio.core.domain.repository.MediaImageEntry
import com.mine.mio.core.domain.repository.MediaImageInfo
import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.domain.repository.MediaRelayNotConfigured
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MediaSettings
import com.mine.mio.core.domain.repository.StoredMediaImage
import com.mine.mio.core.model.Provider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.io.OutputStream

// 验证 PluginMediaApiImpl 对接 MediaRepository 的元数据映射、R2 URL 回落 null、Base64 导出与超限/已删保护。
class PluginMediaApiImplTest {

    @Test
    fun `info、outboundUrl 与 toBase64 正常映射并在未配 R2 时返回 null`() = runBlocking {
        val repo = FakeMediaRepository(relayConfigured = false)
        val api = PluginMediaApiImpl(repo)

        val info = api.getInfo("mio-image://v1/pic-1")
        assertEquals(640, info.width)
        assertEquals("image/png", info.mime)
        assertTrue(info.hasLocal)

        assertNull(api.outboundUrl("mio-image://v1/pic-1"))
        assertEquals("https://cdn.test/direct.png", api.outboundUrl("https://cdn.test/direct.png"))

        val b64 = api.toBase64("mio-image://v1/pic-1")
        assertEquals("AQID", b64.base64)
        assertEquals("image/png", b64.mime)
    }

    @Test
    fun `已配 R2 返回复用公网链接，超限或已删媒体抛可读错误`() = runBlocking {
        val repo = FakeMediaRepository(relayConfigured = true)
        val api = PluginMediaApiImpl(repo)

        assertEquals("https://r2.test/signed/pic-1", api.outboundUrl("mio-image://v1/pic-1"))

        val deletedErr = runCatching { api.toBase64("mio-image://v1/deleted") }.exceptionOrNull()
        assertTrue(deletedErr is MediaImageDeleted)

        val hugeErr = runCatching { api.toBase64("mio-image://v1/huge") }.exceptionOrNull()
        assertTrue(hugeErr is IllegalArgumentException && hugeErr.message.orEmpty().contains("上限"))
    }

    internal class FakeMediaRepository(private val relayConfigured: Boolean, private val original: File? = null) : MediaRepository {
        override val settings = MutableStateFlow(MediaSettings())
        override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) = Unit
        override suspend fun testConnection() = Unit
        override suspend fun setCloudOutput(enabled: Boolean) = Unit
        override suspend fun usesImageUrls(provider: Provider, modelKey: String, wireId: String) = false
        override suspend fun setImageUrls(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) = Unit
        override suspend fun outboundImageUrl(reference: String): String {
            if (!relayConfigured) throw MediaRelayNotConfigured()
            return "https://r2.test/signed/${reference.substringAfterLast("/")}"
        }
        override suspend fun storeGeneratedImage(image: ImageBytes, description: String) = StoredMediaImage("ref", File("x"))
        override fun images(): Flow<List<MediaImageEntry>> = flowOf(emptyList())
        override suspend fun imageInfo(reference: String) = MediaImageInfo(
            title = "pic.png",
            localFile = File("pic.png"),
            sha256 = "deadbeef",
            mime = "image/png",
            sizeBytes = 3,
            width = 640,
            height = 480,
            deleted = reference.endsWith("deleted"),
        )
        override fun imageLink(reference: String): Flow<MediaLink?> = flowOf(null)
        override suspend fun refreshImageLink(reference: String) = MediaLink("https://r2.test/x")
        override suspend fun previewUrl(reference: String) = "file://pic.png"
        override suspend fun localCopy(reference: String): File? = original
        override suspend fun saveLocal(reference: String) = File("pic.png")
        override suspend fun restoreOriginal(reference: String, image: ImageBytes) = File("pic.png")
        override fun observeImageStorage(): Flow<GalleryImageStorage> = flowOf(GalleryImageStorage(0, 0))
        override suspend fun exportBase64(reference: String, destination: OutputStream) {
            if (reference.endsWith("huge")) {
                val chunk = ByteArray(1024 * 1024) { 'A'.code.toByte() }
                repeat(13) { destination.write(chunk) }
            } else {
                destination.write("AQID".toByteArray(Charsets.US_ASCII))
            }
        }
    }
}
