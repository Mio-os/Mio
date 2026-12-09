package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.media.EncodedImageBytes
import com.mine.mio.core.domain.media.ImageBounds
import com.mine.mio.core.domain.media.PlatformMediaCodec
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ModelMediaCapabilities
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.workenv.env.HostWorkEnvFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// workenv_read_file 多模态读取（含模型能力守卫与防崩溃捕获）+ workenv_edit_file 原子批量编辑 + workenv_write_file 追加写单测。
class WorkEnvMediaAndBatchEditTest {

    private val stubCodec = object : PlatformMediaCodec {
        override fun probeImage(file: File): ImageBounds? {
            val head = runCatching { file.inputStream().use { it.readNBytes(4) } }.getOrNull() ?: return null
            return if (head.size >= 4 && head[0] == 0x89.toByte() && head[1] == 0x50.toByte()) {
                ImageBounds(320, 240, "image/png")
            } else null
        }

        override fun encodeJpeg(
            file: File,
            maxEdge: Int,
            maxPixels: Long,
            quality: Int,
            normalizeExif: Boolean,
        ): EncodedImageBytes? = null

        override fun isVideoReadable(file: File): Boolean = true
    }

    private fun fakeMedia(libraryDir: File) = object : MediaRepository {
        private val refs = mutableMapOf<String, File>()
        override val settings = MutableStateFlow(com.mine.mio.core.domain.repository.MediaSettings())
        override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) = Unit
        override suspend fun testConnection() = Unit
        override suspend fun setCloudOutput(enabled: Boolean) = Unit
        override suspend fun usesImageUrls(provider: com.mine.mio.core.model.Provider, modelKey: String, wireId: String) = false
        override suspend fun setImageUrls(provider: com.mine.mio.core.model.Provider, modelKey: String, wireId: String, enabled: Boolean) = Unit
        override suspend fun outboundImageUrl(reference: String) = reference
        override suspend fun storeGeneratedImage(image: ImageBytes, description: String) = error("unused")
        override suspend fun importImage(image: ImageBytes, name: String): String {
            libraryDir.mkdirs()
            val out = File(libraryDir, name.ifBlank { "img.png" })
            out.outputStream().use { image.writeTo(it) }
            val ref = "mio-image://v1/${out.name}"
            refs[ref] = out
            return ref
        }
        override suspend fun ownsLocalImage(file: File): Boolean = file.parentFile?.canonicalFile == libraryDir.canonicalFile
        override fun images() = flowOf(emptyList<com.mine.mio.core.domain.repository.MediaImageEntry>())
        override suspend fun imageInfo(reference: String) = error("unused")
        override fun imageLink(reference: String) = flowOf(null)
        override suspend fun refreshImageLink(reference: String) = error("unused")
        override suspend fun previewUrl(reference: String) = reference
        override suspend fun localCopy(reference: String): File? = refs[reference]
        override suspend fun saveLocal(reference: String) = error("unused")
        override suspend fun restoreOriginal(reference: String, image: ImageBytes) = error("unused")
        override fun observeImageStorage() = flowOf(com.mine.mio.core.domain.repository.GalleryImageStorage(0, 0L))
        override suspend fun exportBase64(reference: String, destination: java.io.OutputStream) = Unit
    }

    @Test
    fun `workenv_read_file respects model vision and video capabilities without throwing`(@TempDir temp: File) = runBlocking {
        val engine = HostWorkEnvFactory.create(baseDir = File(temp, "workenv"), defaultDirectAccess = false)
        val s1 = ChatSession(id = "s1", assistantId = "a1", title = "会话", config = SessionConfig())
        val gallery = fakeMedia(File(temp, "gallery"))
        val tools = workenvTools(engine, selectionFor("s1"), fakeAssistants(), fakeSessions(s1), media = gallery, mediaCodec = stubCodec)
        val readTool = tools.first { it.definition.name == WorkEnvReadFileTool.TOOL_NAME }

        val workDir = engine.defaultNativeRoots().workspace.apply { mkdirs() }
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(24)
        File(workDir, "shot.png").writeBytes(pngBytes)
        // ISO BMFF / MP4 ftyp header
        val mp4Bytes = byteArrayOf(0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70, 0x69, 0x73, 0x6F, 0x6D) + ByteArray(64)
        File(workDir, "clip.mp4").writeBytes(mp4Bytes)
        // MP3 ID3 header
        File(workDir, "voice.mp3").writeBytes(byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x00) + ByteArray(16))

        suspend fun invokeRead(path: String, cap: ModelMediaCapabilities): com.mine.mio.core.model.ToolResultContent {
            val args = buildJsonObject { put("path", path) }
            return readTool.invoke(
                args,
                ToolCallContext(
                    tool = readTool,
                    name = readTool.definition.name,
                    arguments = args,
                    sessionId = "s1",
                    mediaCapabilities = cap,
                ),
            )
        }

        // 1. 模型未开启读图 → 优雅报错且不附带 modelImages
        val noVision = ModelMediaCapabilities(supportsImageInput = false, supportsVideoInput = false, modelDisplayName = "纯文本模型")
        val imgDenied = invokeRead("shot.png", noVision)
        assertTrue(imgDenied.isError, imgDenied.text)
        assertTrue(imgDenied.text.contains("未开启图片输入"), imgDenied.text)
        assertTrue(imgDenied.modelImages.isEmpty())

        // 2. 模型开启读图 → 成功返回并入图库，且支持后续通过 mio-image:// 再次读取
        val withVision = ModelMediaCapabilities(supportsImageInput = true, supportsVideoInput = false, modelDisplayName = "视觉模型")
        val imgOk = invokeRead("shot.png", withVision)
        assertFalse(imgOk.isError, imgOk.text)
        assertEquals(listOf("mio-image://v1/shot.png"), imgOk.modelImages)
        assertEquals(listOf("mio-image://v1/shot.png"), imgOk.images)

        val libOk = invokeRead("mio-image://v1/shot.png", withVision)
        assertFalse(libOk.isError, libOk.text)
        assertEquals(listOf("mio-image://v1/shot.png"), libOk.modelImages)

        val libDenied = invokeRead("mio-image://v1/shot.png", noVision)
        assertTrue(libDenied.isError)
        assertTrue(libDenied.modelImages.isEmpty())

        // 3. 模型未开启读视频 → 优雅报错且不附带 modelVideos
        val vidDenied = invokeRead("clip.mp4", withVision)
        assertTrue(vidDenied.isError, vidDenied.text)
        assertTrue(vidDenied.text.contains("未开启视频输入"), vidDenied.text)
        assertTrue(vidDenied.modelVideos.isEmpty())

        // 4. 模型开启读视频 → 返回 modelVideos
        val withVideo = ModelMediaCapabilities(supportsImageInput = true, supportsVideoInput = true, modelDisplayName = "多模态视频模型")
        val vidOk = invokeRead("clip.mp4", withVideo)
        assertFalse(vidOk.isError, vidOk.text)
        assertEquals(1, vidOk.modelVideos.size)
        assertEquals("video/mp4", vidOk.modelVideos.single().mime)

        // 5. 音频暂不支持直接传输 → 优雅报错不崩溃
        val audioErr = invokeRead("voice.mp3", withVideo)
        assertTrue(audioErr.isError, audioErr.text)
        assertTrue(audioErr.text.contains("音频"), audioErr.text)
    }

    @Test
    fun `workenv_edit_file supports atomic multi-edit and workenv_write_file supports append`(@TempDir temp: File) = runBlocking {
        val engine = HostWorkEnvFactory.create(baseDir = File(temp, "workenv"), defaultDirectAccess = false)
        val s1 = ChatSession(id = "s1", assistantId = "a1", title = "会话", config = SessionConfig())
        val tools = workenvTools(engine, selectionFor("s1"), fakeAssistants(), fakeSessions(s1))
        val writeTool = tools.first { it.definition.name == WorkEnvWriteFileTool.TOOL_NAME }
        val editTool = tools.first { it.definition.name == WorkEnvEditFileTool.TOOL_NAME }

        suspend fun call(tool: com.mine.mio.core.domain.tool.Tool, args: JsonObject) =
            tool.invoke(args, ToolCallContext(tool = tool, name = tool.definition.name, arguments = args, sessionId = "s1"))

        // 1. append 写新文件 + 追加到已有文件
        val w1 = call(writeTool, buildJsonObject { put("path", "notes.txt"); put("content", "line1\n"); put("append", true) })
        assertFalse(w1.isError, w1.text)
        val w2 = call(writeTool, buildJsonObject { put("path", "notes.txt"); put("content", "line2\nline3\n"); put("append", true) })
        assertFalse(w2.isError, w2.text)
        val file = File(engine.defaultNativeRoots().workspace, "notes.txt")
        assertEquals("line1\nline2\nline3\n", file.readText())

        // 2. edits[] 原子失败回滚（第 2 项找不到 → 第 1 项不落盘）
        val failBatch = call(
            editTool,
            buildJsonObject {
                put("path", "notes.txt")
                putJsonArray("edits") {
                    addJsonObject { put("old_text", "line1"); put("new_text", "LINE_ONE") }
                    addJsonObject { put("old_text", "NO_SUCH_LINE"); put("new_text", "X") }
                }
            },
        )
        assertTrue(failBatch.isError, failBatch.text)
        assertTrue(failBatch.text.contains("第 2 项编辑失败"), failBatch.text)
        assertEquals("line1\nline2\nline3\n", file.readText(), "原子批量编辑失败时不得写入任何部分改动")

        // 3. edits[] 原子批量成功
        val okBatch = call(
            editTool,
            buildJsonObject {
                put("path", "notes.txt")
                putJsonArray("edits") {
                    addJsonObject { put("old_text", "line1"); put("new_text", "LINE_ONE") }
                    addJsonObject { put("old_text", "line3"); put("new_text", "LINE_THREE") }
                }
            },
        )
        assertFalse(okBatch.isError, okBatch.text)
        assertEquals("LINE_ONE\nline2\nLINE_THREE\n", file.readText())
    }

    private fun selectionFor(sessionId: String) = ChatSelection(
        store = object : SelectionStore {
            override val modelId = MutableStateFlow("")
            override val assistantId = MutableStateFlow("a1")
            override val sessionId = MutableStateFlow(sessionId)
            override suspend fun setModelId(id: String) = Unit
            override suspend fun setAssistantId(id: String) = Unit
            override suspend fun setSessionId(id: String) = Unit
            override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) = Unit
            override fun startupSnapshot(): StartupSnapshot = StartupSnapshot()
            override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
        },
        sessionRepo = fakeSessions(),
    )

    private fun fakeAssistants(): AssistantRepository = object : AssistantRepository {
        private val a = Assistant(id = "a1", name = "测试助手", avatar = "")
        override val assistants: Flow<List<Assistant>> = flowOf(listOf(a))
        override fun assistantsSnapshot(): List<Assistant> = listOf(a)
        override suspend fun assistantsNow(): List<Assistant> = listOf(a)
        override suspend fun getById(id: String): Assistant? = if (id == "a1") a else null
        override suspend fun upsert(assistant: Assistant) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun copy(id: String): Assistant? = null
    }

    private fun fakeSessions(vararg items: ChatSession): SessionRepository = object : SessionRepository {
        private val map = items.associateBy { it.id }
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(items.toList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(items.toList())
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = items.map { it.id }
        override suspend fun mainSessionIds(): List<String> = items.map { it.id }
        override suspend fun getById(id: String): ChatSession? = map[id]
        override fun observeById(id: String): Flow<ChatSession?> = flowOf(map[id])
        override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
        override suspend fun upsert(session: ChatSession) = Unit
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun delete(ids: List<String>) = Unit
        override suspend fun setPinned(id: String, pinned: Boolean) = Unit
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
        override suspend fun rename(id: String, title: String) = Unit
        override suspend fun touch(id: String) = Unit
        override suspend fun sweepOrphanChildren() = Unit
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
    }
}
