package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.ChannelChatType
import com.mine.mio.core.domain.tool.ChannelInboundMessage
import com.mine.mio.core.domain.tool.ChannelOutboundMessage
import com.mine.mio.core.domain.tool.ChannelSessionRef
import com.mine.mio.core.domain.tool.ToolCallContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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

// 真实成品包回归：直接读取 design/插件样例/telegram_bot.zip 经 PluginManager 走完整安装门、长轮询、命令、出站分段与主动工具。
class TelegramBotPluginPackageTest {

    @TempDir
    lateinit var root: File

    private fun locateZip(): File {
        val candidates = listOf(
            File("design/插件样例/telegram_bot.zip"),
            File("../../design/插件样例/telegram_bot.zip"),
        )
        return candidates.first { it.isFile }
    }

    @Test
    fun `telegram_bot zip 通过真实安装门并跑通命令注册、轮询、分段回发与主动工具`() = runBlocking {
        val calls = mutableListOf<Pair<String, String>>()
        val updatesJson = """
            {
              "ok": true,
              "result": [
                {
                  "update_id": 10,
                  "message": {
                    "message_id": 1,
                    "from": {"id": 101, "first_name": "Alice"},
                    "chat": {"id": 101, "type": "private"},
                    "text": "/start"
                  }
                },
                {
                  "update_id": 11,
                  "message": {
                    "message_id": 2,
                    "message_thread_id": 42,
                    "is_topic_message": true,
                    "from": {"id": 102, "first_name": "Bob"},
                    "chat": {"id": -10088, "type": "supergroup"},
                    "text": "/id"
                  }
                },
                {
                  "update_id": 12,
                  "message": {
                    "message_id": 3,
                    "from": {"id": 101, "first_name": "Alice"},
                    "chat": {"id": 101, "type": "private"},
                    "text": "/new"
                  }
                },
                {
                  "update_id": 13,
                  "message": {
                    "message_id": 4,
                    "from": {"id": 101, "first_name": "Alice"},
                    "chat": {"id": 101, "type": "private"},
                    "text": "/stop"
                  }
                },
                {
                  "update_id": 14,
                  "message": {
                    "message_id": 5,
                    "from": {"id": 103, "first_name": "Carol"},
                    "chat": {"id": -10088, "type": "supergroup"},
                    "text": "/ask 今日天气"
                  }
                },
                {
                  "update_id": 15,
                  "message": {
                    "message_id": 6,
                    "from": {"id": 104, "first_name": "Dave"},
                    "chat": {"id": -10088, "type": "supergroup"},
                    "text": "@mio_test_bot 帮我总结",
                    "entities": [{"type": "mention", "offset": 0, "length": 13}]
                  }
                },
                {
                  "update_id": 16,
                  "message": {
                    "message_id": 7,
                    "from": {"id": 105, "first_name": "Eve"},
                    "chat": {"id": -10088, "type": "supergroup"},
                    "text": "普通群闲聊"
                  }
                }
              ]
            }
        """.trimIndent()

        val http = PluginHttpClient { req ->
            val method = req.url.substringAfterLast('/')
            calls += method to (req.body ?: "")
            val body = when (method) {
                "getMe" -> """{"ok":true,"result":{"id":999,"is_bot":true,"username":"mio_test_bot"}}"""
                "getUpdates" -> updatesJson
                else -> """{"ok":true,"result":true}"""
            }
            PluginHttpResponse(status = 200, ok = true, body = body)
        }

        val manager = PluginManager(File(root, "plugins"), httpClient = http)
        val staged = manager.stageFromZip(locateZip().readBytes(), File(root, "staging"))
        assertEquals("telegram_bot", staged.manifest.id)
        assertEquals(listOf("telegram_style"), staged.skillNames)
        manager.installFrom(staged.stagingDir, emptySet())
        manager.setConfigValue("telegram_bot", "bot_token", "123:ABC")
        manager.setConfigValue("telegram_bot", "assistant_id", "ast-1")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val runtime = PluginChannelRuntime(manager, scope)
            val emitted = mutableListOf<ChannelInboundMessage>()
            val resets = mutableListOf<ChannelSessionRef>()
            val stops = mutableListOf<ChannelSessionRef>()

            runtime.poll(
                pluginId = "telegram_bot",
                onEmit = { emitted += it },
                onResetSession = { resets += it; true },
                onStop = { stops += it; true },
            )

            // 验证官方 setMyCommands 分别按 default、私聊和群聊注册，并显式设置菜单按钮
            val cmdBodies = calls.filter { it.first == "setMyCommands" }.map { it.second }
            assertEquals(3, cmdBodies.size)
            assertTrue(cmdBodies.any { it.contains("\"default\"") && it.contains("\"start\"") })
            assertTrue(cmdBodies.any { it.contains("all_private_chats") && it.contains("\"sync\"") })
            assertTrue(cmdBodies.any { it.contains("all_group_chats") && it.contains("\"ask\"") })
            assertTrue(calls.any { it.first == "setChatMenuButton" && it.second.contains("\"commands\"") })

            // 验证 /new 和 /stop 触发宿主公共通道控制回调
            assertEquals(1, resets.size)
            assertEquals("101", resets[0].chatId)
            assertEquals(1, stops.size)
            assertEquals("101", stops[0].chatId)

            // 验证 /id 回复包含 Topic ID
            assertTrue(calls.any { it.first == "sendMessage" && it.second.contains("Topic ID：42") })

            // 验证 3 条转发进内核的消息（/ask、@mention、普通群闲聊）
            assertEquals(3, emitted.size)
            assertEquals("今日天气", emitted[0].text)
            assertTrue(emitted[0].mentioned)
            assertEquals("帮我总结", emitted[1].text)
            assertTrue(emitted[1].mentioned)
            assertEquals("普通群闲聊", emitted[2].text)
            assertFalse(emitted[2].mentioned)
            assertEquals(ChannelChatType.GROUP, emitted[2].chatType)
            assertEquals("17", manager.storage.kvGet("telegram_bot", "update_offset"))

            // 验证 on_send 超 4000 字分段 + threadId + sendPhoto
            calls.clear()
            runtime.send(
                "telegram_bot",
                ChannelOutboundMessage(
                    chatId = "-10088",
                    threadId = "42",
                    replyToMessageId = "6",
                    text = "A".repeat(4500),
                    images = listOf("https://cdn.example.com/pic.png"),
                ),
            )
            val sentMsgs = calls.filter { it.first == "sendMessage" }
            assertEquals(2, sentMsgs.size, "4500 字应切分为 2 条消息发送")
            assertTrue(sentMsgs[0].second.contains("\"message_thread_id\":42"))
            assertTrue(sentMsgs[0].second.contains("\"message_id\":6"))
            assertFalse(sentMsgs[1].second.contains("reply_parameters"))
            assertEquals(1, calls.count { it.first == "sendPhoto" && it.second.contains("https://cdn.example.com/pic.png") })

            // 验证两个主动工具
            val tools = manager.pluginTools().associateBy { it.definition.name }
            val sendTool = tools.getValue("telegram_send_message")
            val sendRes = sendTool.invoke(
                buildJsonObject { put("chat_id", "101"); put("text", "主动推送测试") },
                ToolCallContext(sendTool, "telegram_send_message", JsonObject(emptyMap()), "s1"),
            )
            assertFalse(sendRes.isError)
            assertTrue(sendRes.text.contains("chat_id=101"))

            val syncTool = tools.getValue("telegram_sync_commands")
            val syncRes = syncTool.invoke(
                JsonObject(emptyMap()),
                ToolCallContext(syncTool, "telegram_sync_commands", JsonObject(emptyMap()), "s1"),
            )
            assertFalse(syncRes.isError)
            assertTrue(syncRes.text.contains("@mio_test_bot"))
        } finally {
            scope.cancel()
        }
    }
}
