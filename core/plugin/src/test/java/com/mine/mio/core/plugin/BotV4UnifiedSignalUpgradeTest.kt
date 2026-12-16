package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginAgentCompactResult
import com.mine.mio.core.domain.tool.PluginAgentRegenerateResult
import com.mine.mio.core.domain.tool.PluginAgentSendInput
import com.mine.mio.core.domain.tool.PluginAgentSendResult
import com.mine.mio.core.domain.tool.PluginAgentStatus
import com.mine.mio.core.domain.tool.PluginAgentSteerInput
import com.mine.mio.core.domain.tool.PluginAgentSteerResult
import com.mine.mio.core.domain.tool.PluginAppendMessageInput
import com.mine.mio.core.domain.tool.PluginAssistantConfigSummary
import com.mine.mio.core.domain.tool.PluginAssistantSummary
import com.mine.mio.core.domain.tool.PluginCreateAssistantInput
import com.mine.mio.core.domain.tool.PluginCreateSessionInput
import com.mine.mio.core.domain.tool.PluginHostApi
import com.mine.mio.core.domain.tool.PluginMessageSummary
import com.mine.mio.core.domain.tool.PluginModelSummary
import com.mine.mio.core.domain.tool.PluginRuntimeEvent
import com.mine.mio.core.domain.tool.PluginSessionSummary
import com.mine.mio.core.domain.tool.PluginSignalEvents
import com.mine.mio.core.domain.tool.PluginTtsInput
import com.mine.mio.core.domain.tool.PluginTtsResult
import com.mine.mio.core.domain.tool.PluginUpdateAssistantInput
import com.mine.mio.core.domain.tool.PluginUpdateSessionInput
import com.mine.mio.core.domain.tool.PluginVoiceApi
import com.mine.mio.core.domain.tool.PluginVoiceProfileSummary
import com.mine.mio.core.domain.tool.PluginAsrInput
import com.mine.mio.core.domain.tool.PluginAsrResult
import com.mine.mio.core.domain.tool.ToolCallContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64

// 专项回归测试：验证升级后的 telegram_bot.zip (v4.0.0) 与 qq_bot.zip (v3.0.0) 新能力全链路：
// 1) 统一信号灯驱动：绑定会话的自动化/外部回复（initiatedBySelf=false）自动回推，未绑定会话静默跳过；
// 2) 运行中智能插话（mio.agent.steer）、远程指令（/compact /retry /model /status）；
// 3) TG 相册合并 + 引用消息上下文 + typing 刷新 + TTS 语音工具 + 主动推送工具；
// 4) QQ 文本附件读入 + 主动推送工具 + 超被动窗切主动消息。
class BotV4UnifiedSignalUpgradeTest {

    private fun locateZip(name: String): File = listOf(
        File("examples/plugins/$name"),
        File("../../examples/plugins/$name"),
    ).firstOrNull(File::isFile) ?: error("找不到打包产物 $name")

    @Test
    fun `telegram_bot v4 覆盖自动化同步 steer 远程指令 相册引用与主动推送工具`() = runBlocking {
        val requests = mutableListOf<PluginHttpRequest>()
        var pollRound = 0
        val fakeHttp = PluginHttpClient { req ->
            requests += req
            when {
                req.url.endsWith("/getMe") -> PluginHttpResponse(200, true, body = """{"ok":true,"result":{"username":"mio_v4_bot"}}""")
                req.url.endsWith("/setMyCommands") || req.url.endsWith("/sendChatAction") ->
                    PluginHttpResponse(200, true, body = """{"ok":true,"result":true}""")
                req.url.endsWith("/getFile") -> {
                    val fid = Json.parseToJsonElement(req.body.orEmpty()).jsonObject["file_id"]?.jsonPrimitive?.content.orEmpty()
                    PluginHttpResponse(200, true, body = """{"ok":true,"result":{"file_path":"photos/$fid.jpg","file_size":1024}}""")
                }
                req.url.endsWith("/getUpdates") -> {
                    pollRound += 1
                    val updates = when (pollRound) {
                        // 第 1 轮：同一 media_group_id 两张图 + 引用消息 → 应合并为 1 次 agent.send
                        1 -> """[
                          {"update_id":10,"message":{"message_id":1,"chat":{"id":777,"type":"private","first_name":"Alice"},"from":{"id":777,"first_name":"Alice"},"media_group_id":"alb1","caption":"对比这两张图","reply_to_message":{"message_id":0,"from":{"first_name":"Bob"},"text":"原图参考"},"photo":[{"file_id":"p1"}]}},
                          {"update_id":11,"message":{"message_id":2,"chat":{"id":777,"type":"private","first_name":"Alice"},"from":{"id":777,"first_name":"Alice"},"media_group_id":"alb1","photo":[{"file_id":"p2"}]}}
                        ]"""
                        // 第 2 轮：AI 运行中补发消息 → 自动走 steer；再发 /compact 与 /model gpt-5
                        2 -> """[
                          {"update_id":12,"message":{"message_id":3,"chat":{"id":777,"type":"private","first_name":"Alice"},"from":{"id":777,"first_name":"Alice"},"text":"补充一点细节"}},
                          {"update_id":13,"message":{"message_id":4,"chat":{"id":777,"type":"private","first_name":"Alice"},"from":{"id":777,"first_name":"Alice"},"text":"/compact"}},
                          {"update_id":14,"message":{"message_id":5,"chat":{"id":777,"type":"private","first_name":"Alice"},"from":{"id":777,"first_name":"Alice"},"text":"/model gpt-5"}},
                          {"update_id":15,"message":{"message_id":6,"chat":{"id":777,"type":"private","first_name":"Alice"},"from":{"id":777,"first_name":"Alice"},"text":"/status"}}
                        ]"""
                        else -> "[]"
                    }
                    PluginHttpResponse(200, true, body = """{"ok":true,"result":$updates}""")
                }
                else -> PluginHttpResponse(200, true, body = """{"ok":true,"result":{"message_id":99}}""")
            }
        }
        val host = RichFakeHost()
        val dir = Files.createTempDirectory("tg-v4-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val manager = PluginManager(dir, httpClient = fakeHttp, hostApiProvider = { host }, jsEngine = NodeTestJsEngine())
            val staged = manager.stageFromZip(locateZip("telegram_bot.zip").readBytes(), File(dir, "staging"))
            manager.installFrom(staged.stagingDir, emptySet(), removeSource = true, confirmHighRisk = true)
            manager.setConfigValue("telegram_bot", "bot_token", "TOK")
            manager.setConfigValue("telegram_bot", "assistant_id", "a1")

            val bridge = PluginRuntimeBridge(manager, scope)
            bridge.start("telegram_bot")

            // 1) 相册合并 + 引用消息
            bridge.poll("telegram_bot")
            assertEquals(1, host.sent.size, "同相册 2 张图应合并为 1 次 agent.send")
            assertEquals(2, host.sent[0].third.images.size)
            assertTrue(host.sent[0].third.text.contains("[引用消息 · Bob]"))
            assertTrue(host.sent[0].third.text.contains("对比这两张图"))
            val boundSessionId = host.sent[0].second

            // 2) turn.before 触发 typing；运行中补发自动走 steer；/compact /model /status 生效
            bridge.dispatchEvent("telegram_bot", PluginRuntimeEvent(type = PluginSignalEvents.TURN_BEFORE, sessionId = boundSessionId, initiatedBySelf = true))
            assertTrue(requests.any { it.url.endsWith("/sendChatAction") })

            host.runningSessions += boundSessionId
            bridge.poll("telegram_bot")
            assertEquals(1, host.steered.size, "运行中补发消息应走 mio.agent.steer")
            assertEquals("补充一点细节", host.steered[0].second.text)
            assertEquals(listOf(boundSessionId), host.compacted)
            assertEquals("m-gpt5", host.sessionConfig["chatModelId"]?.jsonPrimitive?.content)

            // 3) 绑定会话收到自动化回复（initiatedBySelf=false）→ 自动同步推送；未绑定会话静默跳过
            val beforeAuto = requests.count { it.url.endsWith("/sendMessage") }
            bridge.dispatchEvent(
                "telegram_bot",
                PluginRuntimeEvent(
                    type = PluginSignalEvents.OUTPUT_READY,
                    sessionId = boundSessionId,
                    runId = "auto-run-1",
                    outputId = "out-auto-1",
                    text = "定时日报推送",
                    initiatedBySelf = false,
                ),
            )
            bridge.dispatchEvent(
                "telegram_bot",
                PluginRuntimeEvent(
                    type = PluginSignalEvents.OUTPUT_READY,
                    sessionId = "unrelated-session",
                    runId = "auto-run-2",
                    outputId = "out-auto-2",
                    text = "绝不能泄露",
                    initiatedBySelf = false,
                ),
            )
            val autoSent = requests.filter { it.url.endsWith("/sendMessage") }.drop(beforeAuto)
            assertEquals(1, autoSent.size)
            assertTrue(autoSent[0].body.orEmpty().contains("定时日报推送"))
            assertFalse(autoSent[0].body.orEmpty().contains("reply_parameters"), "非插件发起回复不应挂旧 reply_parameters")

            // 4) 主动工具：telegram_send_message & telegram_send_voice
            val sendTool = manager.pluginTools().single { it.definition.name == "telegram_send_message" }
            val sendArgs = buildJsonObject { put("text", "跨会话主动提醒") }
            val sendRes = sendTool.invoke(sendArgs, ToolCallContext(sendTool, "telegram_send_message", sendArgs, "other"))
            assertFalse(sendRes.isError, sendRes.text)
            assertTrue(requests.last { it.url.endsWith("/sendMessage") }.body.orEmpty().contains("跨会话主动提醒"))

            val voiceTool = manager.pluginTools().single { it.definition.name == "telegram_send_voice" }
            val voiceArgs = buildJsonObject { put("text", "你好，这是语音条") }
            val voiceRes = voiceTool.invoke(voiceArgs, ToolCallContext(voiceTool, "telegram_send_voice", voiceArgs, "other"))
            assertFalse(voiceRes.isError, voiceRes.text)
            assertTrue(requests.any { it.url.endsWith("/sendVoice") })
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun `qq_bot v3 覆盖文本附件读入 自动化自动回推 远程指令与主动推送工具`() = runBlocking {
        val requests = mutableListOf<PluginHttpRequest>()
        val fakeHttp = PluginHttpClient { req ->
            requests += req
            when {
                req.url.endsWith("/app/getAppAccessToken") ->
                    PluginHttpResponse(200, true, body = """{"access_token":"TOK","expires_in":7200}""")
                req.url.endsWith("/gateway") ->
                    PluginHttpResponse(200, true, body = """{"url":"wss://qq.test/ws"}""")
                req.url == "https://cdn.qq.test/notes.md" ->
                    PluginHttpResponse(200, true, body = "# 会议纪要\n明天上午十点评审")
                else -> PluginHttpResponse(200, true, body = """{"id":"m-ok"}""")
            }
        }
        val host = RichFakeHost()
        val dir = Files.createTempDirectory("qq-v3-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val manager = PluginManager(
                dir,
                httpClient = fakeHttp,
                hostApiProvider = { host },
                webSocketClient = PluginWebSocketClient { _, _ ->
                    object : PluginWebSocketHandle {
                        override fun send(text: String) = true
                        override fun close(code: Int, reason: String) = Unit
                    }
                },
                jsEngine = NodeTestJsEngine(),
            )
            val staged = manager.stageFromZip(locateZip("qq_bot.zip").readBytes(), File(dir, "staging"))
            manager.installFrom(staged.stagingDir, emptySet(), removeSource = true, confirmHighRisk = true)
            manager.setConfigValue("qq_bot", "app_id", "1001")
            manager.setConfigValue("qq_bot", "app_secret", "SEC")
            manager.setConfigValue("qq_bot", "assistant_id", "a1")

            val bridge = PluginRuntimeBridge(manager, scope)
            // 1) 收到含 .md 文本附件的私聊消息 → 自动下载读入上下文
            val inboundPayload = """{"op":0,"s":1,"t":"C2C_MESSAGE_CREATE","d":{"id":"msg-1","content":"总结附件","author":{"user_openid":"u_open_1"},"attachments":[{"filename":"notes.md","content_type":"text/markdown","size":64,"url":"//cdn.qq.test/notes.md"}]}}"""
            bridge.dispatchEvent("qq_bot", PluginRuntimeEvent(type = PluginSignalEvents.WS_MESSAGE, connectionId = "qq_gateway", text = inboundPayload))
            assertEquals(1, host.sent.size)
            assertTrue(host.sent[0].third.text.contains("会议纪要"))
            val boundSessionId = host.sent[0].second

            // 2) 自动化任务在绑定会话产出 output.ready (initiatedBySelf=false) → 自动回推到 QQ；未绑定会话静默跳过
            val beforeAuto = requests.count { it.url.endsWith("/messages") }
            bridge.dispatchEvent(
                "qq_bot",
                PluginRuntimeEvent(
                    type = PluginSignalEvents.OUTPUT_READY,
                    sessionId = boundSessionId,
                    runId = "auto-qq-1",
                    outputId = "out-qq-1",
                    text = "QQ 定时自动化播报",
                    initiatedBySelf = false,
                ),
            )
            bridge.dispatchEvent(
                "qq_bot",
                PluginRuntimeEvent(
                    type = PluginSignalEvents.OUTPUT_READY,
                    sessionId = "other-unbound",
                    runId = "auto-qq-2",
                    outputId = "out-qq-2",
                    text = "不应发送",
                    initiatedBySelf = false,
                ),
            )
            val autoBodies = requests.filter { it.url.endsWith("/messages") }.drop(beforeAuto)
            assertEquals(1, autoBodies.size)
            assertTrue(autoBodies[0].body.orEmpty().contains("QQ 定时自动化播报"))

            // 3) 远程 /compact 指令
            val compactPayload = """{"op":0,"s":2,"t":"C2C_MESSAGE_CREATE","d":{"id":"msg-2","content":"/compact","author":{"user_openid":"u_open_1"}}}"""
            bridge.dispatchEvent("qq_bot", PluginRuntimeEvent(type = PluginSignalEvents.WS_MESSAGE, connectionId = "qq_gateway", text = compactPayload))
            assertEquals(listOf(boundSessionId), host.compacted)

            // 4) 主动推送工具 qq_list_targets & qq_send_message
            val listTool = manager.pluginTools().single { it.definition.name == "qq_list_targets" }
            val listRes = listTool.invoke(JsonObject(emptyMap()), ToolCallContext(listTool, "qq_list_targets", JsonObject(emptyMap()), "other"))
            assertTrue(listRes.text.contains("u_open_1"))

            val sendTool = manager.pluginTools().single { it.definition.name == "qq_send_message" }
            val sendArgs = buildJsonObject { put("text", "跨会话 QQ 主动推送") }
            val sendRes = sendTool.invoke(sendArgs, ToolCallContext(sendTool, "qq_send_message", sendArgs, "other"))
            assertFalse(sendRes.isError, sendRes.text)
            val lastBody = requests.last { it.url.endsWith("/messages") }.body.orEmpty()
            assertTrue(lastBody.contains("跨会话 QQ 主动推送"))
            assertFalse(lastBody.contains("msg_id"), "主动推送工具不带被动 msg_id")
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    private class RichFakeHost : PluginHostApi {
        val sent = mutableListOf<Triple<String, String, PluginAgentSendInput>>()
        val steered = mutableListOf<Pair<String, PluginAgentSteerInput>>()
        val compacted = mutableListOf<String>()
        val runningSessions = mutableSetOf<String>()
        var sessionConfig: JsonObject = buildJsonObject { put("chatModelId", "m-default"); put("presetId", "builtin_default") }
        private val sessions = linkedMapOf<String, PluginSessionSummary>()

        override val voice: PluginVoiceApi = object : PluginVoiceApi {
            override suspend fun listProfiles() = listOf(PluginVoiceProfileSummary("tts1", "默认TTS", "tts", "openai", "alloy", ready = true))
            override suspend fun synthesize(input: PluginTtsInput) =
                PluginTtsResult("audio/ogg", "ogg", Base64.getEncoder().encodeToString("OggS-fake".toByteArray()), 9)
            override suspend fun transcribe(input: PluginAsrInput) = PluginAsrResult("转写文本")
        }

        override fun log(pluginId: String, level: String, message: String) = Unit
        override suspend fun listSessions(assistantId: String?, limit: Int) = sessions.values.toList()
        override suspend fun getSession(sessionId: String) = sessions[sessionId]
        override suspend fun getSessionConfig(sessionId: String) = sessionConfig
        override suspend fun createSession(input: PluginCreateSessionInput): PluginSessionSummary {
            val s = PluginSessionSummary("s-${sessions.size + 1}", input.title, input.assistantId ?: "a1")
            sessions[s.id] = s
            return s
        }
        override suspend fun updateSession(sessionId: String, input: PluginUpdateSessionInput) = sessions.getValue(sessionId)
        override suspend fun updateSessionConfig(sessionId: String, patch: JsonObject): JsonObject {
            sessionConfig = JsonObject(sessionConfig + patch)
            return sessionConfig
        }
        override suspend fun deleteSession(sessionId: String) = sessions.remove(sessionId) != null
        override suspend fun listAssistants() = listOf(PluginAssistantSummary("a1", "Mio"))
        override suspend fun getAssistant(assistantId: String) = listAssistants().firstOrNull { it.id == assistantId }
        override suspend fun getDefaultAssistant() = listAssistants().first()
        override suspend fun getAssistantConfig(assistantId: String) = PluginAssistantConfigSummary("m-default")
        override suspend fun createAssistant(input: PluginCreateAssistantInput) = PluginAssistantSummary("a2", input.name)
        override suspend fun updateAssistant(assistantId: String, input: PluginUpdateAssistantInput) = PluginAssistantSummary(assistantId, input.name ?: "")
        override suspend fun deleteAssistant(assistantId: String) = true
        override suspend fun listModels() = listOf(
            PluginModelSummary("m-default", "Default", "p1", "OpenAI", "gpt-4o"),
            PluginModelSummary("m-gpt5", "GPT-5", "p1", "OpenAI", "gpt-5"),
        )
        override suspend fun getDefaultModel() = listModels().first()
        override suspend fun listMessages(sessionId: String, limit: Int, role: String?) = emptyList<PluginMessageSummary>()
        override suspend fun getMessage(sessionId: String, messageId: String) = null
        override suspend fun appendMessage(sessionId: String, input: PluginAppendMessageInput) = PluginMessageSummary("m1", sessionId, input.role, input.text)
        override suspend fun deleteMessage(sessionId: String, messageId: String) = true
        override suspend fun sendAgentMessage(pluginId: String, sessionId: String, input: PluginAgentSendInput): PluginAgentSendResult {
            sent += Triple(pluginId, sessionId, input)
            return PluginAgentSendResult("run-${sent.size}", sessionId)
        }
        override suspend fun stopAgent(sessionId: String) = runningSessions.remove(sessionId)
        override suspend fun agentStatus(sessionId: String) = PluginAgentStatus(sessionId in runningSessions, null)
        override suspend fun steerAgent(pluginId: String, sessionId: String, input: PluginAgentSteerInput): PluginAgentSteerResult {
            steered += sessionId to input
            return PluginAgentSteerResult(true, sessionId)
        }
        override suspend fun regenerateAgent(pluginId: String, sessionId: String, messageId: String?) =
            PluginAgentRegenerateResult(true, "run-regen", sessionId, messageId ?: "m-last")
        override suspend fun compactSession(sessionId: String): PluginAgentCompactResult {
            compacted += sessionId
            return PluginAgentCompactResult(true, sessionId, "摘要", 3)
        }
    }
}
