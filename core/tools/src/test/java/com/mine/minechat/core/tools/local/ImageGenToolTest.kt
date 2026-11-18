package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ImageGenerationRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.model.ToolResultContent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// generate_image 失败矩阵 + 成功路径单测：失败态 ❌ 可读文本绝不抛；成功 = 落盘 gen_* 且双通道回显（text + images 带 file:// URI）。
class ImageGenToolTest {

    // ---- PNG 魔数开头的合法样本字节 ----
    private val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)

    private val defaultAssistant = Assistant(
        id = "a1", name = "助手甲", avatar = "",
        modelId = "m1", imageModelId = "img1",
    )
    private val defaultModel = ModelInfo(
        id = "img1", wireId = "Kwai-Kolors/Kolors", name = "Kolors", providerId = "p1", type = ModelType.IMAGE,
    )
    private val defaultProvider = Provider(id = "p1", name = "SiliconFlow", type = ProviderType.OpenAI, apiKey = "sk")

    // ---- fakes ----

    internal class FakeSelectionStore(private val snapshot: StartupSnapshot) : SelectionStore {
        override val modelId: Flow<String> = flowOf("")
        override val assistantId: Flow<String> = flowOf(snapshot.assistantId)
        override val sessionId: Flow<String> = flowOf("")
        override suspend fun setModelId(id: String) = Unit
        override suspend fun setAssistantId(id: String) = Unit
        override suspend fun setSessionId(id: String) = Unit
        override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) = Unit
        override fun startupSnapshot(): StartupSnapshot = snapshot
        override fun syncStartupMirror(snapshot: StartupSnapshot) = Unit
    }

    internal class FakeSessionRepo(private val session: ChatSession? = null) : SessionRepository {
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeMemorySessions(parentSessionId: String?): Flow<List<ChatSession>> = flowOf(emptyList())
        override fun observeMemorySessionsOfAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(emptyList())
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
        override suspend fun mainSessionIds(): List<String> = emptyList()
        override suspend fun getById(id: String): ChatSession? = session?.takeIf { it.id == id }
        override fun observeById(id: String): Flow<ChatSession?> = flowOf(session?.takeIf { it.id == id })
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

    internal class FakeAssistantRepo(private val assistant: Assistant?) : AssistantRepository {
        override val assistants: Flow<List<Assistant>> = flowOf(listOfNotNull(assistant))
        override fun assistantsSnapshot(): List<Assistant> = listOfNotNull(assistant)
        override suspend fun assistantsNow(): List<Assistant> = listOfNotNull(assistant)
        override suspend fun getById(id: String): Assistant? = assistant
        override suspend fun upsert(assistant: Assistant) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun copy(id: String): Assistant? = null
        override suspend fun assistantConfig(id: String): SessionConfig = SessionConfig()
        override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) = Unit
    }

    internal class FakeModelRepo(private val model: ModelInfo?) : ModelRepository {
        override val models: Flow<List<ModelInfo>> = flowOf(listOfNotNull(model))
        override fun modelsSnapshot(): List<ModelInfo> = listOfNotNull(model)
        override suspend fun getById(id: String): ModelInfo? = model?.takeIf { it.id == id }
        override suspend fun getByProvider(providerId: String): List<ModelInfo> = listOfNotNull(model)
        override suspend fun upsert(model: ModelInfo) = Unit
        override suspend fun delete(id: String) = Unit
    }

    internal class FakeProviderRepo(private val provider: Provider?) : ProviderRepository {
        override val providers: Flow<List<Provider>> = flowOf(listOfNotNull(provider))
        override suspend fun getById(id: String): Provider? = provider?.takeIf { it.id == id }
        override suspend fun upsert(provider: Provider) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun reorder(orderedIds: List<String>) = Unit
    }

    private class FakeImageGenRepo(
        private val bytes: ByteArray? = null,
        private val failure: Exception? = null,
    ) : ImageGenerationRepository {
        override suspend fun generate(provider: Provider, modelName: String, prompt: String): ByteArray {
            failure?.let { throw it }
            return bytes ?: error("测试未配置返回字节")
        }
    }

    // ---- 装配 ----

    private fun buildTool(
        assistantId: String = "a1",
        assistant: Assistant? = defaultAssistant,
        model: ModelInfo? = defaultModel,
        provider: Provider? = defaultProvider,
        repo: ImageGenerationRepository = FakeImageGenRepo(pngBytes),
        session: ChatSession? = null,
        dir: File,
    ): ImageGenTool {
        val sessionRepo = FakeSessionRepo(session)
        val selection = ChatSelection(FakeSelectionStore(StartupSnapshot(assistantId = assistantId)), sessionRepo)
        return ImageGenTool(
            selection, FakeAssistantRepo(assistant), sessionRepo,
            FakeModelRepo(model), FakeProviderRepo(provider), repo, dir,
        )
    }

    private fun invokePrompt(tool: ImageGenTool, prompt: String?, sessionId: String? = null): ToolResultContent = runBlocking {
        val args = if (prompt == null) JsonObject(emptyMap()) else buildJsonObject { put("prompt", prompt) }
        tool.invoke(
            args,
            ToolCallContext(tool = tool, name = tool.definition.name, arguments = args, sessionId = sessionId.orEmpty()),
        )
    }

    // ---- 失败矩阵（全 ❌ 可读文本，绝不抛） ----

    @Test
    fun `缺少 prompt 报可读错误`() {
        val out = invokePrompt(buildTool(dir = tempDir), null)
        assertTrue(out.isError)
        assertTrue(out.text.contains("prompt"))
        assertTrue(out.text.startsWith("❌"))
    }

    @Test
    fun `未选中助手报可读错误`() {
        val out = invokePrompt(buildTool(assistantId = "", dir = tempDir), "a cat")
        assertTrue(out.isError)
        assertTrue(out.text.contains("未选中助手"))
    }

    @Test
    fun `未绑定生图模型报可读错误`() {
        val out = invokePrompt(
            buildTool(assistant = defaultAssistant.copy(imageModelId = ""), dir = tempDir),
            "a cat",
        )
        assertTrue(out.isError)
        assertTrue(out.text.contains("未绑定生图模型"))
    }

    @Test
    fun `绑定模型悬空报可读错误`() {
        val out = invokePrompt(buildTool(model = null, dir = tempDir), "a cat")
        assertTrue(out.isError)
        assertTrue(out.text.contains("已删除"))
    }

    @Test
    fun `提供商悬空报可读错误`() {
        val out = invokePrompt(buildTool(provider = null, dir = tempDir), "a cat")
        assertTrue(out.isError)
        assertTrue(out.text.contains("服务商已删除"))
    }

    @Test
    fun `提供商非 OpenAI 兼容报可读错误`() {
        val out = invokePrompt(
            buildTool(provider = defaultProvider.copy(type = ProviderType.Google), dir = tempDir),
            "a cat",
        )
        assertTrue(out.isError)
        assertTrue(out.text.contains("OpenAI 兼容"))
    }

    @Test
    fun `生成异常转可读错误文本`() {
        val out = invokePrompt(
            buildTool(repo = FakeImageGenRepo(failure = IllegalStateException("生图请求失败 401： Unauthorized")), dir = tempDir),
            "a cat",
        )
        assertTrue(out.isError)
        assertTrue(out.text.contains("图片生成失败"))
        assertTrue(out.text.contains("401"))
    }

    @Test
    fun `未知格式字节报落盘失败`() {
        val out = invokePrompt(buildTool(repo = FakeImageGenRepo(byteArrayOf(1, 2, 3)), dir = tempDir), "a cat")
        assertTrue(out.isError)
        assertTrue(out.text.contains("落盘失败"))
        assertTrue(out.text.contains("无法识别图片格式"))
    }

    // ---- 会话快照优先 ----

    @Test
    fun `生成期按会话快照取生图模型而不是助手旧值`(@TempDir dir: File) {
        val session = ChatSession(
            id = "s1",
            title = "会话",
            assistantId = "a1",
            config = SessionConfig(imageModelId = "img1"),
        )
        val tool = buildTool(assistant = defaultAssistant.copy(imageModelId = ""), session = session, dir = dir)
        val out = invokePrompt(tool, "a cat", sessionId = "s1")

        assertFalse(out.isError, out.text)
        assertEquals(1, dir.listFiles()?.size)
    }

    // ---- 成功路径（双通道契约） ----

    @Test
    fun `成功落盘且回显 file URI 与文件名`(@TempDir dir: File) {
        val out = invokePrompt(buildTool(dir = dir), "黄昏湖面上的一叶小舟")

        assertFalse(out.isError)
        val file = dir.listFiles()?.singleOrNull() ?: error("应恰好落一个文件")
        assertEquals(pngBytes.toList(), file.readBytes().toList())
        assertEquals(file.canonicalFile, File(java.net.URI(out.images.single())).canonicalFile,
            "images = 展示通道 file:// URI（D6）")
        assertTrue(out.text.contains(file.name), "text 内嵌文件名（D5-r1）")
        assertTrue(out.text.contains(out.images.single()), "text 内嵌同一 URI（D5-r1）")
        assertTrue(out.text.contains("Markdown"), "引导语：告知模型可嵌 markdown（策略甲）")
        assertTrue(out.text.startsWith("✅"))
    }

    @Test
    fun `文件名格式 gen 前缀完整哈希与嗅探扩展名`(@TempDir dir: File) {
        invokePrompt(buildTool(dir = dir), "a cat")
        val name = dir.listFiles()?.singleOrNull()?.name ?: error("应恰好落一个文件")
        assertTrue(Regex("gen_[0-9a-f]{64}\\.png").matches(name), "实际：$name")
    }

    @Test
    fun `JPEG 字节嗅探为 jpg 扩展名`(@TempDir dir: File) {
        invokePrompt(buildTool(repo = FakeImageGenRepo(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 2)), dir = dir), "a cat")
        val name = dir.listFiles()?.singleOrNull()?.name ?: error("应恰好落一个文件")
        assertTrue(name.endsWith(".jpg"))
    }

    // 共享临时目录（非 @TempDir 参数用例）：JUnit5 实例级字段
    @TempDir
    lateinit var tempDir: File
}
