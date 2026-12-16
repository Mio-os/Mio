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
import com.mine.mio.core.domain.tool.PluginMediaFileDto
import com.mine.mio.core.domain.tool.PluginMediaBody
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginSignalEvents
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import com.mine.mio.core.domain.tool.PluginAsrInput
import com.mine.mio.core.domain.tool.PluginAsrResult
import com.mine.mio.core.domain.tool.PluginTtsInput
import com.mine.mio.core.domain.tool.PluginTtsResult
import com.mine.mio.core.domain.tool.PluginVoiceApi
import com.mine.mio.core.domain.tool.PluginVoiceProfileSummary
import com.mine.mio.core.model.RunOutputArtifact
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

// 验证打包产物 examples/plugins/qq_bot.zip (v2.2.1) 全链路闭环：
// Gateway 握手 → 纯图/图文收发 → R2 URL 与本地分片回发图片(msg_type=7) → 好友/群生命周期事件 → 断线 Resume。
class QqBotPluginPackageTest {

    private fun locateZip(): File {
        val candidates = listOf(
            File("examples/plugins/qq_bot.zip"),
            File("../../examples/plugins/qq_bot.zip"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到打包产物 qq_bot.zip，当前工作目录：${File(".").absolutePath}")
    }

    @Test
    fun `qq_bot zip 导入、图片成品回发、群好友事件与Resume全绿`() = runBlocking {
        val httpCalls = mutableListOf<Triple<String, String, String>>()
        val fakeHttp = PluginHttpClient { req ->
            httpCalls += Triple(req.method, req.url, req.body.orEmpty())
            val body = when {
                req.url.endsWith("/app/getAppAccessToken") -> """{"access_token":"TOK_123","expires_in":"7200"}"""
                req.url.endsWith("/gateway") -> """{"url":"wss://api.sgroup.qq.com/websocket"}"""
                req.url.endsWith("/upload_prepare") -> """{"upload_id":"upload-1","parts":[{"index":0,"block_size":"3","presigned_url":"https://upload.invalid/part"}]}"""
                req.url.endsWith("/upload_part_finish") || req.method == "PUT" -> "{}"
                req.url.endsWith("/files") -> """{"file_uuid":"u1","file_info":"FINFO_999","ttl":3600}"""
                req.url.endsWith("/messages") -> """{"id":"sent-1","timestamp":"2026-11-23T00:00:00Z"}"""
                req.url.endsWith("/voice.ogg") -> "T2dnUwAC"
                req.url.endsWith("/voice.amr") -> "AiMhU0lMS19WMw=="
                else -> """{"code":404,"message":"unknown"}"""
            }
            PluginHttpResponse(status = 200, ok = true, body = body)
        }

        val wsSessions = mutableListOf<FakeWsSession>()
        val fakeWs = PluginWebSocketClient { req, listener -> FakeWsSession(req, listener).also { wsSessions += it } }
        val host = FakeHost()
        val root = Files.createTempDirectory("qq-bot-test").toFile()
        val manager = PluginManager(File(root, "plugins"), httpClient = fakeHttp, hostApiProvider = { host }, webSocketClient = fakeWs, jsEngine = NodeTestJsEngine())

        val staged = manager.stageFromZip(locateZip().readBytes(), File(root, "staging"))
        assertEquals("qq_bot", staged.manifest.id)
        assertEquals("3.0.0", staged.manifest.version)
        assertTrue("ws" in staged.manifest.permissions && "media.read" in staged.manifest.permissions && "voice" in staged.manifest.permissions)
        assertEquals(listOf("qq_style"), staged.skillNames)

        manager.installFrom(staged.stagingDir, emptySet(), confirmHighRisk = true)
        manager.setConfigValue("qq_bot", "app_id", "10203040")
        manager.setConfigValue("qq_bot", "app_secret", "SECRET_XYZ")
        manager.setConfigValue("qq_bot", "assistant_id", "ast-1")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val bridge = PluginRuntimeBridge(manager, scope)
            bridge.start("qq_bot")
            val ws1 = wsSessions.single()

            // 1) Hello → Identify + READY
            ws1.listener.onOpen()
            bridge.dispatchEvent("qq_bot", PluginRuntimeEvent(PluginSignalEvents.WS_OPEN, connectionId = "qq_gateway"))
            bridge.dispatchEvent("qq_bot", wsMsg("""{"op":10,"d":{"heartbeat_interval":41250}}"""))
            assertTrue(ws1.sent[0].contains(""""op":2""") && ws1.sent[0].contains("QQBot TOK_123"))
            bridge.dispatchEvent("qq_bot", wsMsg("""{"op":0,"s":1,"t":"READY","d":{"session_id":"sess-qq-1"}}"""))

            // 2) 私聊纯图片消息（content 为空 + 无协议头 //cdn...）→ 放行并规范化 https:// 传入 images
            bridge.dispatchEvent(
                "qq_bot",
                wsMsg("""{"op":0,"s":2,"t":"C2C_MESSAGE_CREATE","d":{"id":"msg-pic-1","content":"","author":{"user_openid":"USER_1"},"attachments":[{"url":"//cdn.qq.com/cat.png","content_type":"image/png","filename":"cat.png"}]}}"""),
            )
            assertEquals(1, host.sentInputs.size)
            assertEquals(listOf("https://cdn.qq.com/cat.png"), host.sentInputs[0].second.images)

            // 3) 成品事件带文字 + 两张生成图（1 张 R2 URL，1 张本地分片）→ /files + msg_type=7
            bridge.dispatchEvent(
                "qq_bot",
                PluginRuntimeEvent(
                    type = PluginSignalEvents.OUTPUT_READY,
                    sessionId = host.createdSessions[0].id,
                    runId = "run-1",
                    originRunId = "run-1",
                    outputId = "output-1",
                    text = "画好了",
                    artifacts = listOf("mio-image://v1/r2-pic", "mio-image://v1/local-pic")
                        .map { RunOutputArtifact("image", it, "generate_image") },
                    initiatedBySelf = true,
                ),
            )
            val uploads = httpCalls.filter { it.second.endsWith("/v2/users/USER_1/files") }
            assertEquals(2, uploads.size)
            assertTrue(uploads[0].third.contains(""""url":"https://r2.test/r2-pic.png""""))
            assertTrue(uploads[1].third.contains(""""upload_id":"upload-1""""))
            assertTrue(uploads.all { it.third.contains("file_name") })
            assertTrue(httpCalls.any { it.first == "PUT" })
            val msgs = httpCalls.filter { it.second.endsWith("/v2/users/USER_1/messages") }
            assertEquals(3, msgs.size)
            assertTrue(msgs[0].third.contains(""""msg_seq":1""") && msgs[0].third.contains("画好了"))
            assertTrue(msgs[1].third.contains(""""msg_type":7""") && msgs[1].third.contains(""""msg_seq":2"""))
            assertTrue(msgs[2].third.contains(""""msg_type":7""") && msgs[2].third.contains(""""msg_seq":3"""))

            // 4) 群聊 @ 带非图片附件 + 退群事件清理路由
            bridge.dispatchEvent(
                "qq_bot",
                wsMsg("""{"op":0,"s":3,"t":"GROUP_AT_MESSAGE_CREATE","d":{"id":"msg-grp-1","content":"<@!99> 看看文件","group_openid":"GRP_1","author":{"member_openid":"MEM_1"},"attachments":[{"url":"https://cdn.qq.com/doc.pdf","content_type":"application/pdf","filename":"doc.pdf"}]}}"""),
            )
            assertTrue(host.sentInputs[1].second.text.contains("doc.pdf"))
            bridge.dispatchEvent("qq_bot", wsMsg("""{"op":0,"s":4,"t":"GROUP_DEL_ROBOT","d":{"group_openid":"GRP_1"}}"""))
            assertTrue(!manager.storage.kvGet("qq_bot", "qq_routes_v1").orEmpty().contains("GRP_1"))

            // 5) 语音附件：成功转写 + 未配置 ASR 占位 + SILK 格式不支持占位
            bridge.dispatchEvent(
                "qq_bot",
                wsMsg("""{"op":0,"s":5,"t":"C2C_MESSAGE_CREATE","d":{"id":"msg-voice-1","content":"","author":{"user_openid":"USER_1"},"attachments":[{"url":"https://cdn.qq.com/voice.ogg","content_type":"voice","filename":"voice.ogg"}]}}"""),
            )
            assertTrue(host.sentInputs[2].second.text.contains("[语音转文字] 你好 QQ"))

            host.voiceProfiles = emptyList()
            bridge.dispatchEvent(
                "qq_bot",
                wsMsg("""{"op":0,"s":6,"t":"C2C_MESSAGE_CREATE","d":{"id":"msg-voice-2","content":"","author":{"user_openid":"USER_1"},"attachments":[{"url":"https://cdn.qq.com/unparsed.amr","content_type":"voice","filename":"unparsed.amr"}]}}"""),
            )
            assertTrue(host.sentInputs[3].second.text.contains("未解析占位") && host.sentInputs[3].second.text.contains("未配置语音转文字（ASR）API"))
            assertTrue(httpCalls.none { it.second.endsWith("/unparsed.amr") })

            host.voiceProfiles = listOf(PluginVoiceProfileSummary("asr-1", "Whisper", "asr", enabled = true, ready = true))
            host.asrError = IllegalArgumentException("unsupported codec")
            bridge.dispatchEvent(
                "qq_bot",
                wsMsg("""{"op":0,"s":7,"t":"C2C_MESSAGE_CREATE","d":{"id":"msg-voice-3","content":"","author":{"user_openid":"USER_1"},"attachments":[{"url":"https://cdn.qq.com/voice.amr","content_type":"voice","filename":"voice.amr"}]}}"""),
            )
            assertTrue(host.sentInputs[4].second.text.contains("未解析占位") && host.sentInputs[4].second.text.contains("QQ SILK"))

            // 6) 断线重连 Resume
            ws1.listener.onClosed(1006, "drop")
            bridge.poll("qq_bot")
            val ws2 = wsSessions[1]
            ws2.listener.onOpen()
            bridge.dispatchEvent("qq_bot", wsMsg("""{"op":10,"d":{"heartbeat_interval":41250}}"""))
            assertTrue(ws2.sent[0].contains(""""op":6""") && ws2.sent[0].contains("sess-qq-1"))
        } finally {
            scope.cancel()
        }
    }

    private fun wsMsg(jsonText: String) =
        PluginRuntimeEvent(PluginSignalEvents.WS_MESSAGE, connectionId = "qq_gateway", text = jsonText)

    private class FakeWsSession(val request: PluginWsConnectRequest, val listener: PluginWebSocketListener) : PluginWebSocketHandle {
        val sent = mutableListOf<String>()
        override fun send(text: String): Boolean { sent += text; return true }
        override fun close(code: Int, reason: String) = Unit
    }

    private class FakeHost : PluginHostApi {
        val createdSessions = mutableListOf<PluginSessionSummary>()
        val sentInputs = mutableListOf<Pair<String, PluginAgentSendInput>>()
        var voiceProfiles = listOf(PluginVoiceProfileSummary("asr-1", "Whisper", "asr", enabled = true, ready = true))
        var asrError: Throwable? = null
        private var seq = 0

        override val voice: PluginVoiceApi = object : PluginVoiceApi {
            override suspend fun listProfiles() = voiceProfiles
            override suspend fun synthesize(input: PluginTtsInput) = PluginTtsResult("audio/mpeg", "mp3", "", 0)
            override suspend fun transcribe(input: PluginAsrInput): PluginAsrResult {
                asrError?.let { throw it }
                return PluginAsrResult("你好 QQ")
            }
        }

        override val media: PluginMediaApi = object : PluginMediaApi {
            override suspend fun getInfo(reference: String) = PluginMediaInfoDto(reference, "img.png", "image/png", 3, 512, 512, "hash", true)
            override suspend fun outboundUrl(reference: String) =
                if (reference.endsWith("r2-pic")) "https://r2.test/r2-pic.png" else null
            override suspend fun toBase64(reference: String) =
                PluginMediaBase64Dto(reference, "image/png", "AQID", 3, "hash")
            override suspend fun fileInfo(reference: String) =
                PluginMediaFileDto(reference, "image.png", "image/png", 3, "md5", "sha1", "md5first")
            override suspend fun fileDigest(reference: String, offset: Long, length: Long) = "md5"
            override suspend fun openBody(reference: String, offset: Long, length: Long): PluginMediaBody {
                val bodyLength = length
                return object : PluginMediaBody {
                    override val length = bodyLength
                    override fun writeTo(destination: java.io.OutputStream) { destination.write(byteArrayOf(1, 2, 3)) }
                }
            }
        }

        override fun log(pluginId: String, level: String, message: String) = Unit
        override suspend fun listSessions(assistantId: String?, limit: Int) = createdSessions.toList()
        override suspend fun getSession(sessionId: String) = createdSessions.firstOrNull { it.id == sessionId }
        override suspend fun createSession(input: PluginCreateSessionInput): PluginSessionSummary {
            seq++
            return PluginSessionSummary("sid-$seq", input.title, input.assistantId ?: "ast-1", "m1").also { createdSessions += it }
        }
        override suspend fun updateSession(sessionId: String, input: PluginUpdateSessionInput) = createdSessions.first { it.id == sessionId }
        override suspend fun deleteSession(sessionId: String) = createdSessions.removeIf { it.id == sessionId }
        override suspend fun listAssistants() = listOf(PluginAssistantSummary("ast-1", "默认助手"))
        override suspend fun getAssistant(assistantId: String) = listAssistants().firstOrNull { it.id == assistantId }
        override suspend fun getDefaultAssistant() = listAssistants().first()
        override suspend fun getAssistantConfig(assistantId: String) = PluginAssistantConfigSummary(chatModelId = "m1")
        override suspend fun createAssistant(input: PluginCreateAssistantInput) = PluginAssistantSummary("a-new", input.name)
        override suspend fun updateAssistant(assistantId: String, input: PluginUpdateAssistantInput) = PluginAssistantSummary(assistantId, input.name ?: "默认")
        override suspend fun deleteAssistant(assistantId: String) = true
        override suspend fun listModels() = listOf(PluginModelSummary("m1", "Model", "p1"))
        override suspend fun getDefaultModel() = listModels().first()
        override suspend fun listMessages(sessionId: String, limit: Int, role: String?) = emptyList<PluginMessageSummary>()
        override suspend fun getMessage(sessionId: String, messageId: String) = null
        override suspend fun appendMessage(sessionId: String, input: PluginAppendMessageInput) = PluginMessageSummary("m1", sessionId, input.role, input.text)
        override suspend fun deleteMessage(sessionId: String, messageId: String) = true
        override suspend fun sendAgentMessage(pluginId: String, sessionId: String, input: PluginAgentSendInput): PluginAgentSendResult {
            sentInputs += sessionId to input
            return PluginAgentSendResult("run-${sentInputs.size}", sessionId)
        }
        override suspend fun stopAgent(sessionId: String) = true
        override suspend fun agentStatus(sessionId: String) = PluginAgentStatus(false)
    }
}
