package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginAgentSendResult
import com.mine.mio.core.domain.tool.PluginAgentStatus
import com.mine.mio.core.domain.tool.PluginAppendMessageInput
import com.mine.mio.core.domain.tool.PluginAsrInput
import com.mine.mio.core.domain.tool.PluginAsrResult
import com.mine.mio.core.domain.tool.PluginAssistantConfigSummary
import com.mine.mio.core.domain.tool.PluginAssistantSummary
import com.mine.mio.core.domain.tool.PluginCreateAssistantInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginMediaApi
import com.mine.mio.core.domain.tool.PluginMediaBase64Dto
import com.mine.mio.core.domain.tool.PluginMediaInfoDto
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginPermissionTier
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginTtsInput
import com.mine.mio.core.domain.tool.PluginTtsResult
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import com.mine.mio.core.domain.tool.PluginVideoBase64Dto
import com.mine.mio.core.domain.tool.PluginVideoInfoDto
import com.mine.mio.core.domain.tool.PluginVoiceApi
import com.mine.mio.core.domain.tool.PluginVoiceProfileSummary
import com.mine.mio.core.domain.tool.ToolCallContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

// 验证 Batch A 权限门控：voice、media.read 与 media.write 分离挂载及调用契约。
class PluginVoiceAndMediaWriteBridgesTest {

    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    @Test
    fun `voice 与 media_write 权限分级与按权挂载严格生效`() = runBlocking {
        assertEquals(PluginPermissionTier.PRIVACY, PluginPermission.VOICE.tier)
        assertEquals(PluginPermissionTier.HIGH_RISK, PluginPermission.MEDIA_WRITE.tier)
        val manager = PluginManager(tempDir("batch-a"), hostApiProvider = { FakeHost() }, jsEngine = NodeTestJsEngine())

        // 1) 仅有 media.read：看不到 voice 与 importImage，媒体读取可用
        val s1 = tempDir("batch-a-ro")
        File(s1, "manifest.json").writeText(
            """{"id":"ro_only","name":"只读","version":"1.0.0","permissions":["media.read"],"tools":[{"name":"probe","description":"探测"}]}""",
        )
        File(s1, "main.js").writeText(
            """async function probe() { return JSON.stringify({ voice: typeof mio.voice, imp: typeof mio.media.importImage, info: typeof mio.media.info }); }""",
        )
        manager.installFrom(s1, emptySet(), confirmHighRisk = true)
        val t1 = manager.pluginTools().first { it.definition.name == "probe" }
        val r1 = t1.invoke(JsonObject(emptyMap()), ToolCallContext(t1, "probe", JsonObject(emptyMap()), "s1"))
        assertTrue(r1.text.contains(""""voice":"undefined""""))
        assertTrue(r1.text.contains(""""imp":"undefined""""))
        assertTrue(r1.text.contains(""""info":"function""""))

        // 2) 声明 voice + media.write：完整调用 TTS / ASR / importImage / delete / videoInfo / videoToBase64
        val s2 = tempDir("batch-a-rw")
        File(s2, "manifest.json").writeText(
            """{"id":"full_a","name":"语音与媒体写","version":"1.0.0","permissions":["voice","media.write"],"tools":[{"name":"run_a","description":"调用"}]}""",
        )
        File(s2, "main.js").writeText(
            """
            async function run_a() {
              const ps = await mio.voice.profiles();
              const tts = await mio.voice.tts("你好", { voice: "alloy" });
              const asr = await mio.voice.asr("AQID", { fileName: "a.wav" });
              const ref = await mio.media.importImage("AQID", "cat.png");
              const del = await mio.media.delete([ref]);
              const vi = await mio.media.videoInfo("mio-video://v1/v1");
              const vb = await mio.media.videoToBase64("mio-video://v1/v1");
              return JSON.stringify({ pCount: ps.length, ttsB64: tts.base64, asrText: asr.text, ref, del, vw: vi.width, vb: vb.base64 });
            }
            """.trimIndent(),
        )
        manager.installFrom(s2, emptySet(), confirmHighRisk = true)
        val t2 = manager.pluginTools().first { it.definition.name == "run_a" }
        val r2 = t2.invoke(JsonObject(emptyMap()), ToolCallContext(t2, "run_a", JsonObject(emptyMap()), "s1"))
        assertTrue(r2.text.contains(""""pCount":1"""))
        assertTrue(r2.text.contains(""""ttsB64":"VFRT""""))
        assertTrue(r2.text.contains(""""asrText":"你好世界""""))
        assertTrue(r2.text.contains(""""ref":"mio-image://v1/imp-1""""))
        assertTrue(r2.text.contains(""""del":1"""))
        assertTrue(r2.text.contains(""""vw":1280"""))
        assertTrue(r2.text.contains(""""vb":"VklE""""))
    }

    private class FakeHost : PluginHostApi {
        override val media: PluginMediaApi = object : PluginMediaApi {
            override suspend fun getInfo(reference: String) = PluginMediaInfoDto(reference)
            override suspend fun outboundUrl(reference: String) = null
            override suspend fun toBase64(reference: String) = PluginMediaBase64Dto(reference, "image/png", "AQID", 3)
            override suspend fun importImage(base64: String, name: String) = "mio-image://v1/imp-1"
            override suspend fun deleteImages(references: List<String>) = references.size
            override suspend fun getVideoInfo(reference: String) = PluginVideoInfoDto("v1", reference, width = 1280, height = 720, hasLocal = true)
            override suspend fun videoToBase64(reference: String) = PluginVideoBase64Dto(reference, "video/mp4", "VklE", 3)
        }
        override val voice: PluginVoiceApi = object : PluginVoiceApi {
            override suspend fun listProfiles() = listOf(PluginVoiceProfileSummary("vp1", "TTS", "tts", "tts-1", "alloy", "mp3", true, true))
            override suspend fun synthesize(input: PluginTtsInput) = PluginTtsResult("audio/mpeg", "mp3", "VFRT", 3)
            override suspend fun transcribe(input: PluginAsrInput) = PluginAsrResult("你好世界")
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
