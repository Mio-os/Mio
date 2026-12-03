package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.media.EncodedImageBytes
import com.mine.mio.core.domain.media.ImageBounds
import com.mine.mio.core.domain.media.PlatformMediaCodec
import com.mine.mio.core.domain.repository.GalleryImageStorage
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.repository.MediaImageEntry
import com.mine.mio.core.domain.repository.MediaImageInfo
import com.mine.mio.core.domain.repository.MediaLink
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MediaSettings
import com.mine.mio.core.domain.repository.StoredMediaImage
import com.mine.mio.core.domain.tool.IMAGE_TOOL_ID
import com.mine.mio.core.domain.tool.READ_IMAGE_TOOL_ID
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.residentTools
import com.mine.mio.core.model.Provider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

// read_image 单测：工具组常驻、路径解析（file:///绝对/相对）及图库原件 SHA-256 复用与变更重导入。
class ReadImageToolTest {

    private class FakeGallery(private val dir: File) : MediaRepository {
        private val byHash = LinkedHashMap<String, StoredMediaImage>()
        private val byRef = LinkedHashMap<String, File>()
        private val ownedFiles = HashSet<String>()
        val importedNames = mutableListOf<String>()

        fun seedOwned(bytes: ByteArray, ext: String = "png"): StoredMediaImage {
            val hash = sha256(bytes)
            val file = File(dir, "$hash.$ext").apply { writeBytes(bytes) }
            val ref = "${LibraryImageReferencePrefix}seed-${byRef.size + 1}"
            val stored = StoredMediaImage(ref, file)
            byHash[hash] = stored
            byRef[ref] = file
            ownedFiles += file.canonicalPath
            return stored
        }

        override suspend fun importImage(image: ImageBytes, name: String): String {
            importedNames += name
            val bytes = ByteArrayOutputStream().also { image.writeTo(it) }.toByteArray()
            val hash = sha256(bytes)
            byHash[hash]?.let { return it.reference }
            val file = File(dir, "$hash.png").apply { writeBytes(bytes) }
            val ref = "${LibraryImageReferencePrefix}imp-${byRef.size + 1}"
            val stored = StoredMediaImage(ref, file)
            byHash[hash] = stored
            byRef[ref] = file
            ownedFiles += file.canonicalPath
            return ref
        }

        override suspend fun ownsLocalImage(file: File): Boolean = file.canonicalPath in ownedFiles
        override suspend fun localCopy(reference: String): File? = byRef[reference]
        fun entryCount(): Int = byRef.size

        override val settings = MutableStateFlow(MediaSettings())
        override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) = Unit
        override suspend fun testConnection() = Unit
        override suspend fun setCloudOutput(enabled: Boolean) = Unit
        override suspend fun usesImageUrls(provider: Provider, modelKey: String, wireId: String) = false
        override suspend fun setImageUrls(provider: Provider, modelKey: String, wireId: String, enabled: Boolean) = Unit
        override suspend fun outboundImageUrl(reference: String) = error("unused")
        override suspend fun storeGeneratedImage(image: ImageBytes, description: String) = error("unused")
        override fun images(): Flow<List<MediaImageEntry>> = flowOf(emptyList())
        override suspend fun imageInfo(reference: String) = MediaImageInfo(title = reference, localFile = byRef[reference])
        override fun imageLink(reference: String): Flow<MediaLink?> = flowOf(null)
        override suspend fun refreshImageLink(reference: String) = error("unused")
        override suspend fun previewUrl(reference: String) = reference
        override suspend fun saveLocal(reference: String) = byRef[reference] ?: error("missing")
        override suspend fun restoreOriginal(reference: String, image: ImageBytes) = error("unused")
        override fun observeImageStorage(): Flow<GalleryImageStorage> = flowOf(GalleryImageStorage(0, 0))
        override suspend fun exportBase64(reference: String, destination: OutputStream) = Unit

        private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private val stubCodec = object : PlatformMediaCodec {
        override fun probeImage(file: File): ImageBounds? =
            if (file.isFile && file.length() > 0L) ImageBounds(640, 480, "image/png") else null

        override fun encodeJpeg(
            file: File, maxEdge: Int, maxPixels: Long, quality: Int, normalizeExif: Boolean,
        ): EncodedImageBytes? = error("read_image 不应自行重编码落盘")

        override fun isVideoReadable(file: File) = false
    }

    private fun callContext(tool: ReadImageTool, path: String) = ToolCallContext(
        tool = tool,
        name = ReadImageTool.TOOL_NAME,
        arguments = buildJsonObject { put("path", path) },
        sessionId = "s1",
    )

    @Test
    fun `读图仅由独立读图组常驻`(@TempDir dir: File) {
        val readImage = ReadImageTool(bases = listOf(dir))
        assertEquals(emptyList<String>(), residentTools(listOf(readImage), listOf(IMAGE_TOOL_ID)).map { it.definition.name })
        assertEquals(listOf("read_image"), residentTools(listOf(readImage), listOf(READ_IMAGE_TOOL_ID)).map { it.definition.name })
    }

    @Test
    fun `读取图库引用直接复用不重复入库且不产生临时副本`(@TempDir dir: File) = runBlocking {
        val galleryDir = File(dir, "gallery").apply { mkdirs() }
        val gallery = FakeGallery(galleryDir)
        val seeded = gallery.seedOwned(byteArrayOf(1, 2, 3, 4))
        val tool = ReadImageTool(bases = listOf(dir), media = gallery, mediaCodec = stubCodec)

        val first = tool.invoke(buildJsonObject { put("path", seeded.reference) }, callContext(tool, seeded.reference))
        val second = tool.invoke(buildJsonObject { put("path", seeded.reference) }, callContext(tool, seeded.reference))

        assertFalse(first.isError)
        assertEquals(listOf(seeded.reference), first.images)
        assertEquals(listOf(seeded.reference), first.modelImages)
        assertEquals(first.images, second.images)
        assertEquals(1, gallery.entryCount())
        assertTrue(gallery.importedNames.isEmpty(), "直接读图库引用无需再走 importImage")
    }

    @Test
    fun `读取已有图库文件路径按哈希复用且不覆写原文件名`(@TempDir dir: File) = runBlocking {
        val galleryDir = File(dir, "gallery").apply { mkdirs() }
        val gallery = FakeGallery(galleryDir)
        val seeded = gallery.seedOwned(byteArrayOf(9, 8, 7, 6))
        val fileUri = "file://${seeded.file.toURI().rawPath}"
        val tool = ReadImageTool(bases = listOf(dir, galleryDir), media = gallery, mediaCodec = stubCodec)

        val first = tool.invoke(buildJsonObject { put("path", fileUri) }, callContext(tool, fileUri))
        val second = tool.invoke(buildJsonObject { put("path", fileUri) }, callContext(tool, fileUri))

        assertFalse(first.isError)
        assertEquals(listOf(seeded.reference), first.images)
        assertEquals(listOf(seeded.reference), second.images)
        assertEquals(listOf(seeded.reference), second.modelImages)
        assertEquals(1, gallery.entryCount())
        assertEquals(listOf("", ""), gallery.importedNames, "已归属图库的文件传空名避免污染原文件名")
    }

    @Test
    fun `外部图片首次导入图库同内容复用改内容后重新导入`(@TempDir dir: File) = runBlocking {
        val galleryDir = File(dir, "gallery").apply { mkdirs() }
        val workDir = File(dir, "work").apply { mkdirs() }
        val external = File(workDir, "diagram.png").apply { writeBytes(byteArrayOf(10, 20, 30)) }
        val gallery = FakeGallery(galleryDir)
        val tool = ReadImageTool(bases = listOf(workDir), media = gallery, mediaCodec = stubCodec)

        val r1 = tool.invoke(buildJsonObject { put("path", "diagram.png") }, callContext(tool, "diagram.png"))
        val r2 = tool.invoke(buildJsonObject { put("path", "diagram.png") }, callContext(tool, "diagram.png"))
        assertFalse(r1.isError)
        assertEquals(r1.images, r2.images, "哈希一致直接复用同一图库引用")
        assertEquals(r1.images, r1.modelImages)
        assertEquals(1, gallery.entryCount())

        // 外部文件内容变化（哈希不匹配）→ 重新复制入库拿到新引用
        external.writeBytes(byteArrayOf(10, 20, 30, 40))
        val r3 = tool.invoke(buildJsonObject { put("path", "diagram.png") }, callContext(tool, "diagram.png"))
        assertFalse(r3.isError)
        assertNotEquals(r1.images, r3.images, "哈希变化必须重新导入新原件")
        assertEquals(2, gallery.entryCount())
        assertTrue(dir.walkTopDown().none { it.name.startsWith("read_") }, "全程不得产出 read_* 临时文件")
    }

    @Test
    fun `file URI 与绝对路径直取`(@TempDir dir: File) {
        val img = File(dir, "a.png").also { Files.write(it.toPath(), byteArrayOf(1)) }
        assertEquals(img.absolutePath, resolveImageFile("file://" + img.absolutePath, listOf(dir))?.absolutePath)
        assertEquals(img.absolutePath, resolveImageFile(img.absolutePath, listOf(dir))?.absolutePath)
    }

    @Test
    fun `相对路径按 bases 顺序命中`(@TempDir dir: File) {
        val upload = File(dir, "upload").also { it.mkdirs() }
        val img = File(upload, "a.png").also { Files.write(it.toPath(), byteArrayOf(1)) }
        assertEquals(img.absolutePath, resolveImageFile("a.png", listOf(dir, upload))?.absolutePath)
    }

    @Test
    fun `不存在与带空格路径`(@TempDir dir: File) {
        assertNull(resolveImageFile("nope.png", listOf(dir)), "不存在 = null，由工具层转可读错误")
        val spaced = File(dir, "a b.png").also { Files.write(it.toPath(), byteArrayOf(1)) }
        assertEquals(spaced.absolutePath, resolveImageFile("file://" + spaced.absolutePath, listOf(dir))?.absolutePath)
    }

    @Test
    fun `通过 workspaceRootFor 解析默认原生工作目录图片`(@TempDir dir: File) = runBlocking {
        val appFiles = File(dir, "app").apply { mkdirs() }
        val workspace = File(dir, "workspace").apply { mkdirs() }
        val galleryDir = File(dir, "gallery").apply { mkdirs() }
        File(workspace, "chart.png").writeBytes(byteArrayOf(7, 8, 9))
        val tool = ReadImageTool(
            bases = listOf(appFiles),
            media = FakeGallery(galleryDir),
            mediaCodec = stubCodec,
            workspaceRootFor = { sid -> if (sid == "s1") workspace else null },
        )
        val res = tool.invoke(buildJsonObject { put("path", "chart.png") }, callContext(tool, "chart.png"))
        assertFalse(res.isError, res.text)
        assertEquals(1, res.modelImages.size)
    }
}
