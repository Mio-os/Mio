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
import com.mine.mio.core.domain.tool.ToolCallContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

// 验证打包产物 design/插件样例/telegram_bot.zip (v2.0.0) 可完整导入并在新 Mio 宿主 API 下闭环运行：
// on_start 自动同步命令 → /start 立即创建真实会话 → 普通私聊复用并投递 → on_event 回发/跳过 NO_REPLY/失败提醒 → /new 切新会话 → 群聊缓冲。
class TelegramBotPluginPackageTest {

    private fun locateZip(): File {
        val candidates = listOf(
            File("design/插件样例/telegram_bot.zip"),
            File("../../design/插件样例/telegram_bot.zip"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到打包产物 telegram_bot.zip，当前工作目录：${File(".").absolutePath}")
    }

    @Test
    fun `telegram_bot v2 zip 导入、start 立即建会话、收发回环与群聊缓冲全绿`() = runBlocking {
        val httpCalls = mutableListOf<Pair<String, String>>()
        var pollRound = 0
        val fakeHttp = PluginHttpClient { req ->
            val method = req.url.substringAfterLast("/")
            httpCalls += method to (req.body ?: "")
            val body = when (method) {
                "getMe" -> """{"ok":true,"result":{"id":999,"is_bot":true,"username":"mio_test_bot"}}"""
                "setMyCommands", "setChatMenuButton" -> """{"ok":true,"result":true}"""
                "getUpdates" -> {
                    pollRound++
                    when (pollRound) {
                        1 -> """{"ok":true,"result":[
                            {"update_id":101,"message":{"message_id":1,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"text":"/start"}},
                            {"update_id":102,"message":{"message_id":2,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"text":"你好 Mio"}}
                        ]}"""
                        2 -> """{"ok":true,"result":[
                            {"update_id":103,"message":{"message_id":3,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"text":"/new"}},
                            {"update_id":104,"message":{"message_id":4,"chat":{"id":1001,"type":"private"},"from":{"id":7,"first_name":"小明"},"text":"/stop"}},
                            {"update_id":105,"message":{"message_id":5,"chat":{"id":-2002,"type":"supergroup","title":"测试群"},"from":{"id":8,"first_name":"甲"},"text":"刚才在讨论方案"}},
                            {"update_id":106,"message":{"message_id":6,"chat":{"id":-2002,"type":"supergroup","title":"测试群"},"from":{"id":9,"first_name":"乙"},"text":"@mio_test_bot 总结一下"}}
                        ]}"""
                        else -> """{"ok":true,"result":[]}"""
                    }
                }
                "sendMessage" -> """{"ok":true,"result":{"message_id":888}}"""
                else -> """{"ok":false,"description":"unknown $method"}"""
            }
            PluginHttpResponse(status = 200, ok = true, body = body)
        }

        val host = FakeHost()
        val root = Files.createTempDirectory("tg-v2-test").toFile()
        val manager = PluginManager(File(root, "plugins"), httpClient = fakeHttp, hostApiProvider = { host })
        val staged = manager.stageFromZip(locateZip().readBytes(), File(root, "staging"))

        assertEquals("telegram_bot", staged.manifest.id)
        assertEquals("2.0.0", staged.manifest.version)
        assertEquals(4, staged.manifest.settings.size)
        assertFalse("messages.read" in staged.manifest.permissions)
        assertEquals(listOf("telegram_send_message"), staged.manifest.tools.map { it.name })
        assertEquals(listOf("telegram_style"), staged.skillNames)

        manager.installFrom(staged.stagingDir, existingToolNames = emptySet())
        manager.setConfigValue("telegram_bot", "bot_token", "123456:FAKE_TOKEN")
        manager.setConfigValue("telegram_bot", "assistant_id", "ast-1")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val runtime = PluginRuntimeBridge(manager, scope)
            runtime.start("telegram_bot")
            assertTrue(httpCalls.any { it.first == "setMyCommands" })
            assertTrue(httpCalls.any { it.first == "setChatMenuButton" })

            // 第 1 轮：/start 立刻建真实会话 + 下一句直接复用该会话投递
            runtime.poll("telegram_bot")
            assertEquals(1, host.createdSessions.size)
            val dmSession1 = host.createdSessions[0].id
            assertEquals(1, host.sentMessages.size)
            assertEquals(dmSession1, host.sentMessages[0].first)
            assertEquals("你好 Mio", host.sentMessages[0].second)

            // on_event：回复回发、NO_REPLY 静默、turn.failed 给用户清晰报错
            val beforeSend = httpCalls.count { it.first == "sendMessage" }
            runtime.dispatchEvent("telegram_bot", PluginRuntimeEvent(PluginRuntimeEventTypes.TURN_ENDED, dmSession1, text = "你好呀", initiatedBySelf = true))
            runtime.dispatchEvent("telegram_bot", PluginRuntimeEvent(PluginRuntimeEventTypes.TURN_ENDED, dmSession1, text = "NO_REPLY", initiatedBySelf = true))
            runtime.dispatchEvent("telegram_bot", PluginRuntimeEvent(PluginRuntimeEventTypes.TURN_FAILED, dmSession1, error = "尚未选择模型", initiatedBySelf = true))
            val sentAfterEvents = httpCalls.filter { it.first == "sendMessage" }.drop(beforeSend)
            assertEquals(2, sentAfterEvents.size)
            assertTrue(sentAfterEvents[0].second.contains("你好呀"))
            assertTrue(sentAfterEvents[1].second.contains("尚未选择模型"))

            // 第 2 轮：/new 立刻建全新会话 + /stop 停会话 + 群聊旁路缓冲在 @ 时拼装带入
            runtime.poll("telegram_bot")
            assertEquals(3, host.createdSessions.size)
            val dmSession2 = host.createdSessions[1].id
            assertNotEquals(dmSession1, dmSession2)
            assertEquals(listOf(dmSession2), host.stoppedSessions)
            val groupSent = host.sentMessages.last()
            assertTrue(groupSent.second.contains("刚才在讨论方案"))
            assertTrue(groupSent.second.contains("@mio_test_bot 总结一下"))

            // 主动发送 AI 工具
            val tool = manager.pluginTools().single()
            val toolArgs = buildJsonObject {
                put("chat_id", "1001")
                put("text", "定时提醒")
            }
            val toolOut = tool.invoke(
                toolArgs,
                ToolCallContext(tool = tool, name = tool.definition.name, arguments = toolArgs, sessionId = "s1"),
            )
            assertFalse(toolOut.isError)
        } finally {
            scope.cancel()
        }
    }

    private class FakeHost : PluginHostApi {
        val createdSessions = mutableListOf<PluginSessionSummary>()
        val sentMessages = mutableListOf<Pair<String, String>>()
        val stoppedSessions = mutableListOf<String>()
        private var seq = 0

        override fun log(pluginId: String, level: String, message: String) = Unit
        override suspend fun listSessions(assistantId: String?, limit: Int) = createdSessions.toList()
        override suspend fun getSession(sessionId: String) = createdSessions.firstOrNull { it.id == sessionId }
        override suspend fun createSession(input: PluginCreateSessionInput): PluginSessionSummary {
            seq++
            val s = PluginSessionSummary(
                id = "sid-$seq",
                title = input.title.ifBlank { "会话 $seq" },
                assistantId = input.assistantId ?: "ast-1",
                modelId = "m-default",
            )
            createdSessions += s
            return s
        }
        override suspend fun updateSession(sessionId: String, input: PluginUpdateSessionInput) = createdSessions.first { it.id == sessionId }
        override suspend fun deleteSession(sessionId: String) = createdSessions.removeIf { it.id == sessionId }
        override suspend fun listAssistants() = listOf(PluginAssistantSummary("ast-1", "默认助手"))
        override suspend fun getAssistant(assistantId: String) = listAssistants().firstOrNull { it.id == assistantId }
        override suspend fun getDefaultAssistant() = listAssistants().first()
        override suspend fun getAssistantConfig(assistantId: String) = PluginAssistantConfigSummary(chatModelId = "m-default")
        override suspend fun createAssistant(input: PluginCreateAssistantInput) = PluginAssistantSummary("ast-new", input.name)
        override suspend fun updateAssistant(assistantId: String, input: PluginUpdateAssistantInput) = PluginAssistantSummary(assistantId, input.name ?: "默认助手")
        override suspend fun deleteAssistant(assistantId: String) = true
        override suspend fun listModels() = listOf(PluginModelSummary("m-default", "Model", "p1"))
        override suspend fun getDefaultModel() = listModels().first()
        override suspend fun listMessages(sessionId: String, limit: Int, role: String?) = emptyList<PluginMessageSummary>()
        override suspend fun getMessage(sessionId: String, messageId: String) = null
        override suspend fun appendMessage(sessionId: String, input: PluginAppendMessageInput) = PluginMessageSummary("m1", sessionId, input.role, input.text)
        override suspend fun deleteMessage(sessionId: String, messageId: String) = true
        override suspend fun sendAgentMessage(pluginId: String, sessionId: String, input: PluginAgentSendInput): PluginAgentSendResult {
            sentMessages += sessionId to input.text
            return PluginAgentSendResult(runId = "run-${sentMessages.size}", sessionId = sessionId)
        }
        override suspend fun stopAgent(sessionId: String): Boolean {
            stoppedSessions += sessionId
            return true
        }
        override suspend fun agentStatus(sessionId: String) = PluginAgentStatus(running = false)
    }
}
