package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginAgentSendResult
import com.mine.mio.core.domain.tool.PluginAgentStatus
import com.mine.mio.core.domain.tool.PluginAppendMessageInput
import com.mine.mio.core.domain.tool.PluginAssistantConfigSummary
import com.mine.mio.core.domain.tool.PluginAssistantSummary
import com.mine.mio.core.domain.tool.PluginCreateAssistantInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginMediaApi
import com.mine.mio.core.domain.tool.PluginMediaBase64Dto
import com.mine.mio.core.domain.tool.PluginMediaInfoDto
import com.mine.mio.core.domain.tool.PluginVideoInfoDto
import com.mine.mio.core.domain.tool.PluginVideoBase64Dto
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import com.mine.mio.core.domain.tool.ToolCallContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

// 验证 media.read 权限门控与 mio.media.info / outboundUrl / toBase64 桥接行为。
class PluginMediaBridgesTest {

    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    @Test
    fun `未声明 media_read 时 mio_media 为 undefined，声明后可正常读取信息与内容`() = runBlocking {
        assertEquals(PluginPermissionTier.PRIVACY, PluginPermission.MEDIA_READ.tier)
        val fakeHost = FakeMediaHost()
        val manager = PluginManager(tempDir("media-plugins"), hostApiProvider = { fakeHost }, jsEngine = NodeTestJsEngine())

        // 1) 未声明 media.read
        val s1 = tempDir("media-deny")
        File(s1, "manifest.json").writeText(
            """{"id":"no_media","name":"无媒体","version":"1.0.0","permissions":["http"],"tools":[{"name":"probe","description":"探测"}]}""",
        )
        File(s1, "main.js").writeText("""async function probe() { return typeof mio.media; }""")
        manager.installFrom(s1, emptySet())
        val t1 = manager.pluginTools().first { it.definition.name == "probe" }
        val r1 = t1.invoke(JsonObject(emptyMap()), ToolCallContext(t1, "probe", JsonObject(emptyMap()), "s1"))
        assertEquals("undefined", r1.text)

        // 2) 声明 media.read
        val s2 = tempDir("media-allow")
        File(s2, "manifest.json").writeText(
            """{"id":"with_media","name":"有媒体","version":"1.0.0","permissions":["media.read"],"tools":[{"name":"inspect","description":"读媒体"}]}""",
        )
        File(s2, "main.js").writeText(
            """
            async function inspect() {
              const info = await mio.media.info("mio-image://v1/img-1");
              const url = await mio.media.outboundUrl("mio-image://v1/img-1");
              const noUrl = await mio.media.outboundUrl("mio-image://v1/local");
              const b64 = await mio.media.toBase64("mio-image://v1/local");
              const video = await mio.media.videoInfo("mio-video://v1/video");
              const videoBytes = await mio.media.videoToBase64("mio-video://v1/video");
              return JSON.stringify({ w: info.width, url, noUrl, b64: b64.base64,
                video: video.id, videoBytes: videoBytes.base64, write: typeof mio.media.delete });
            }
            """.trimIndent(),
        )
        manager.installFrom(s2, emptySet())
        val t2 = manager.pluginTools().first { it.definition.name == "inspect" }
        val r2 = t2.invoke(JsonObject(emptyMap()), ToolCallContext(t2, "inspect", JsonObject(emptyMap()), "s1"))
        assertTrue(r2.text.contains(""""w":512"""))
        assertTrue(r2.text.contains(""""url":"https://r2.test/img-1.png""""))
        assertTrue(r2.text.contains(""""noUrl":null"""))
        assertTrue(r2.text.contains(""""b64":"AQID""""))
        assertTrue(r2.text.contains(""""video":"video""""))
        assertTrue(r2.text.contains(""""videoBytes":"BAUG""""))
        assertTrue(r2.text.contains(""""write":"undefined""""))
    }

    internal open class FakeMediaHost : PluginHostApi {
        override val media: PluginMediaApi = object : PluginMediaApi {
            override suspend fun getInfo(reference: String) =
                PluginMediaInfoDto(reference = reference, title = "img.png", mime = "image/png", sizeBytes = 3, width = 512, height = 512, sha256 = "abc", hasLocal = true)
            override suspend fun outboundUrl(reference: String) =
                if (reference.endsWith("img-1")) "https://r2.test/img-1.png" else null
            override suspend fun toBase64(reference: String) =
                PluginMediaBase64Dto(reference = reference, mime = "image/png", base64 = "AQID", sizeBytes = 3, sha256 = "abc")
            override suspend fun getVideoInfo(reference: String) = PluginVideoInfoDto("video", reference)
            override suspend fun videoToBase64(reference: String) = PluginVideoBase64Dto(reference, base64 = "BAUG", sizeBytes = 3)
        }
        override fun log(pluginId: String, level: String, message: String) = Unit
        override suspend fun listSessions(assistantId: String?, limit: Int) = emptyList<PluginSessionSummary>()
        override suspend fun getSession(sessionId: String) = null
        override suspend fun createSession(input: PluginCreateSessionInput) = PluginSessionSummary("s", "t", "a")
        override suspend fun updateSession(sessionId: String, input: PluginUpdateSessionInput) = PluginSessionSummary("s", "t", "a")
        override suspend fun deleteSession(sessionId: String) = false
        override suspend fun listAssistants() = emptyList<PluginAssistantSummary>()
        override suspend fun getAssistant(assistantId: String) = null
        override suspend fun getDefaultAssistant() = null
        override suspend fun getAssistantConfig(assistantId: String) = null
        override suspend fun createAssistant(input: PluginCreateAssistantInput) = PluginAssistantSummary("a", "n")
        override suspend fun updateAssistant(assistantId: String, input: PluginUpdateAssistantInput) = PluginAssistantSummary("a", "n")
        override suspend fun deleteAssistant(assistantId: String) = false
        override suspend fun listModels() = emptyList<PluginModelSummary>()
        override suspend fun getDefaultModel() = null
        override suspend fun listMessages(sessionId: String, limit: Int, role: String?) = emptyList<PluginMessageSummary>()
        override suspend fun getMessage(sessionId: String, messageId: String) = null
        override suspend fun appendMessage(sessionId: String, input: PluginAppendMessageInput) = PluginMessageSummary("m", sessionId, "user")
        override suspend fun deleteMessage(sessionId: String, messageId: String) = false
        override suspend fun sendAgentMessage(pluginId: String, sessionId: String, input: PluginAgentSendInput) = PluginAgentSendResult("r", sessionId)
        override suspend fun stopAgent(sessionId: String) = false
        override suspend fun agentStatus(sessionId: String) = PluginAgentStatus(false)
    }
}
