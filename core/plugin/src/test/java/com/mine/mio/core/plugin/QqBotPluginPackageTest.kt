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

// 验证打包产物 design/插件样例/qq_bot.zip 可完整导入并在通用 mio.ws + mio.http 宿主下跑通 QQ 官方 Bot 全链路：
// getAppAccessToken → /gateway → ws.connect → Hello/Identify → READY → C2C/群@ → Agent 回复回发(msg_id+递增msg_seq) → 断线 Resume。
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
    fun `qq_bot zip 导入、Gateway 握手、私聊群聊收发与断线 Resume 全绿`() = runBlocking {
        val httpCalls = mutableListOf<Triple<String, String, String>>()
        val fakeHttp = PluginHttpClient { req ->
            httpCalls += Triple(req.method, req.url, req.body.orEmpty())
            val body = when {
                req.url.endsWith("/app/getAppAccessToken") -> """{"access_token":"TOK_123","expires_in":"7200"}"""
                req.url.endsWith("/gateway") -> """{"url":"wss://api.sgroup.qq.com/websocket"}"""
                req.url.contains("/v2/users/") || req.url.contains("/v2/groups/") -> """{"id":"sent-1","timestamp":"2026-11-23T00:00:00Z"}"""
                else -> """{"code":404,"message":"unknown"}"""
            }
            PluginHttpResponse(status = 200, ok = true, body = body)
        }

        val wsSessions = mutableListOf<FakeWsSession>()
        val fakeWs = PluginWebSocketClient { req, listener ->
            FakeWsSession(req, listener).also { wsSessions += it }
        }
        val host = FakeHost()
        val root = Files.createTempDirectory("qq-bot-test").toFile()
        val manager = PluginManager(File(root, "plugins"), httpClient = fakeHttp, hostApiProvider = { host }, webSocketClient = fakeWs)

        val staged = manager.stageFromZip(locateZip().readBytes(), File(root, "staging"))
        assertEquals("qq_bot", staged.manifest.id)
        assertTrue("ws" in staged.manifest.permissions)
        assertEquals(listOf("qq_style"), staged.skillNames)

        manager.installFrom(staged.stagingDir, emptySet())
        manager.setConfigValue("qq_bot", "app_id", "10203040")
        manager.setConfigValue("qq_bot", "app_secret", "SECRET_XYZ")
        manager.setConfigValue("qq_bot", "assistant_id", "ast-1")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val bridge = PluginRuntimeBridge(manager, scope)
            bridge.start("qq_bot")
            assertEquals(1, wsSessions.size)
            val ws1 = wsSessions[0]
            assertEquals("wss://api.sgroup.qq.com/websocket", ws1.request.url)

            // 1) Open + Hello → 自动发 Identify（op=2, QQBot TOK_123, intents=1<<25）
            ws1.listener.onOpen()
            bridge.dispatchEvent("qq_bot", PluginRuntimeEvent(PluginRuntimeEventTypes.WS_OPEN, connectionId = "qq_gateway"))
            bridge.dispatchEvent(
                "qq_bot",
                PluginRuntimeEvent(PluginRuntimeEventTypes.WS_MESSAGE, connectionId = "qq_gateway", text = """{"op":10,"d":{"heartbeat_interval":41250}}"""),
            )
            assertEquals(1, ws1.sent.size)
            assertTrue(ws1.sent[0].contains(""""op":2"""))
            assertTrue(ws1.sent[0].contains("QQBot TOK_123"))
            assertTrue(ws1.sent[0].contains("33554432"))

            // 2) READY → 保存 session_id
            bridge.dispatchEvent(
                "qq_bot",
                PluginRuntimeEvent(PluginRuntimeEventTypes.WS_MESSAGE, connectionId = "qq_gateway", text = """{"op":0,"s":1,"t":"READY","d":{"session_id":"sess-qq-1"}}"""),
            )

            // 3) 私聊消息 → 自动创建 Mio 会话并触发 agent.send
            bridge.dispatchEvent(
                "qq_bot",
                PluginRuntimeEvent(
                    PluginRuntimeEventTypes.WS_MESSAGE,
                    connectionId = "qq_gateway",
                    text = """{"op":0,"s":2,"t":"C2C_MESSAGE_CREATE","d":{"id":"msg-c2c-1","content":"你好 QQ","author":{"user_openid":"USER_OPEN_1"}}}""",
                ),
            )
            assertEquals(1, host.createdSessions.size)
            assertEquals("你好 QQ", host.sentMessages[0].second)

            // 4) Mio 回合结束（超长文本测试分段递增 msg_seq）→ 回发至 /v2/users/USER_OPEN_1/messages
            val longReply = "A".repeat(1900)
            bridge.dispatchEvent(
                "qq_bot",
                PluginRuntimeEvent(PluginRuntimeEventTypes.TURN_ENDED, sessionId = host.createdSessions[0].id, text = longReply, initiatedBySelf = true),
            )
            val c2cReplies = httpCalls.filter { it.second.contains("/v2/users/USER_OPEN_1/messages") }
            assertEquals(2, c2cReplies.size)
            assertTrue(c2cReplies[0].third.contains(""""msg_id":"msg-c2c-1""""))
            assertTrue(c2cReplies[0].third.contains(""""msg_seq":1"""))
            assertTrue(c2cReplies[1].third.contains(""""msg_seq":2"""))

            // 5) 群聊 @ 消息 → 清理 <@!...> 前缀并回发至 /v2/groups/GRP_1/messages
            bridge.dispatchEvent(
                "qq_bot",
                PluginRuntimeEvent(
                    PluginRuntimeEventTypes.WS_MESSAGE,
                    connectionId = "qq_gateway",
                    text = """{"op":0,"s":3,"t":"GROUP_AT_MESSAGE_CREATE","d":{"id":"msg-grp-1","content":"<@!12345> 帮我总结","group_openid":"GRP_1","author":{"member_openid":"MEM_9"}}}""",
                ),
            )
            assertEquals(2, host.createdSessions.size)
            assertTrue(host.sentMessages[1].second.contains("帮我总结"))
            bridge.dispatchEvent(
                "qq_bot",
                PluginRuntimeEvent(PluginRuntimeEventTypes.TURN_ENDED, sessionId = host.createdSessions[1].id, text = "总结完成", initiatedBySelf = true),
            )
            val grpReplies = httpCalls.filter { it.second.contains("/v2/groups/GRP_1/messages") }
            assertEquals(1, grpReplies.size)
            assertTrue(grpReplies[0].third.contains("总结完成"))

            // 6) 断线后 on_poll 自动重连并在 Hello 时发送 op=6 Resume
            ws1.listener.onClosed(1006, "network drop")
            bridge.poll("qq_bot")
            assertEquals(2, wsSessions.size)
            val ws2 = wsSessions[1]
            ws2.listener.onOpen()
            bridge.dispatchEvent(
                "qq_bot",
                PluginRuntimeEvent(PluginRuntimeEventTypes.WS_MESSAGE, connectionId = "qq_gateway", text = """{"op":10,"d":{"heartbeat_interval":41250}}"""),
            )
            assertTrue(ws2.sent[0].contains(""""op":6"""))
            assertTrue(ws2.sent[0].contains("sess-qq-1"))
        } finally {
            scope.cancel()
        }
    }

    private class FakeWsSession(
        val request: PluginWsConnectRequest,
        val listener: PluginWebSocketListener,
    ) : PluginWebSocketHandle {
        val sent = mutableListOf<String>()
        override fun send(text: String): Boolean { sent += text; return true }
        override fun close(code: Int, reason: String) = Unit
    }

    private class FakeHost : PluginHostApi {
        val createdSessions = mutableListOf<PluginSessionSummary>()
        val sentMessages = mutableListOf<Pair<String, String>>()
        private var seq = 0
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
            sentMessages += sessionId to input.text
            return PluginAgentSendResult("run-${sentMessages.size}", sessionId)
        }
        override suspend fun stopAgent(sessionId: String) = true
        override suspend fun agentStatus(sessionId: String) = PluginAgentStatus(false)
    }
}
