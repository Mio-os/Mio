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
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginRuntimeEventTypes
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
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

// 验证打包产物 design/插件样例/qq_bot.zip (v1.1.0) 全链路闭环：
// Gateway 握手 → 纯图/图文收发 → R2 URL 与 Base64 双路回发图片(msg_type=7) → 好友/群生命周期事件 → 断线 Resume。
class QqBotPluginPackageTest {

    private fun locateZip(): File {
        val candidates = listOf(
            File("design/插件样例/qq_bot.zip"),
            File("../../design/插件样例/qq_bot.zip"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到打包产物 qq_bot.zip，当前工作目录：${File(".").absolutePath}")
    }

    @Test
    fun `qq_bot v1_1 zip 导入、收发图片、R2与Base64回发、群好友事件与Resume全绿`() = runBlocking {
        val httpCalls = mutableListOf<Triple<String, String, String>>()
        val fakeHttp = PluginHttpClient { req ->
            httpCalls += Triple(req.method, req.url, req.body.orEmpty())
            val body = when {
                req.url.endsWith("/app/getAppAccessToken") -> """{"access_token":"TOK_123","expires_in":"7200"}"""
                req.url.endsWith("/gateway") -> """{"url":"wss://api.sgroup.qq.com/websocket"}"""
                req.url.endsWith("/files") -> """{"file_uuid":"u1","file_info":"FINFO_999","ttl":3600}"""
                req.url.endsWith("/messages") -> """{"id":"sent-1","timestamp":"2026-11-23T00:00:00Z"}"""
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
        assertEquals("2.0.0", staged.manifest.version)
        assertTrue("ws" in staged.manifest.permissions && "media.read" in staged.manifest.permissions)
        assertEquals(listOf("qq_style"), staged.skillNames)

        manager.installFrom(staged.stagingDir, emptySet())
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
            bridge.dispatchEvent("qq_bot", PluginRuntimeEvent(PluginRuntimeEventTypes.WS_OPEN, connectionId = "qq_gateway"))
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

            // 3) Mio 回合结束带文字 + 两张生成图（1 张命中 R2 URL，1 张回落 Base64）→ 分步调 /files + msg_type=7
            bridge.dispatchEvent(
                "qq_bot",
                PluginRuntimeEvent(
                    type = PluginRuntimeEventTypes.TURN_ENDED,
                    sessionId = host.createdSessions[0].id,
                    text = "画好了",
                    images = listOf("mio-image://v1/r2-pic", "mio-image://v1/local-pic"),
                    initiatedBySelf = true,
                ),
            )
            val uploads = httpCalls.filter { it.second.endsWith("/v2/users/USER_1/files") }
            assertEquals(2, uploads.size)
            assertTrue(uploads[0].third.contains(""""url":"https://r2.test/r2-pic.png""""))
            assertTrue(uploads[1].third.contains(""""file_data":"AQID""""))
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

            // 5) 断线重连 Resume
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
        PluginRuntimeEvent(PluginRuntimeEventTypes.WS_MESSAGE, connectionId = "qq_gateway", text = jsonText)

    private class FakeWsSession(val request: PluginWsConnectRequest, val listener: PluginWebSocketListener) : PluginWebSocketHandle {
        val sent = mutableListOf<String>()
        override fun send(text: String): Boolean { sent += text; return true }
        override fun close(code: Int, reason: String) = Unit
    }

    private class FakeHost : PluginHostApi {
        val createdSessions = mutableListOf<PluginSessionSummary>()
        val sentInputs = mutableListOf<Pair<String, PluginAgentSendInput>>()
        private var seq = 0

        override val media: PluginMediaApi = object : PluginMediaApi {
            override suspend fun getInfo(reference: String) = PluginMediaInfoDto(reference, "img.png", "image/png", 3, 512, 512, "hash", true)
            override suspend fun outboundUrl(reference: String) =
                if (reference.endsWith("r2-pic")) "https://r2.test/r2-pic.png" else null
            override suspend fun toBase64(reference: String) =
                PluginMediaBase64Dto(reference, "image/png", "AQID", 3, "hash")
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
