package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.ChannelChatType
import com.mine.mio.core.domain.tool.ChannelInboundMessage
import com.mine.mio.core.domain.tool.ChannelOutboundMessage
import com.mine.mio.core.domain.tool.ChannelTargetBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertFailsWith

// P2 公共通道契约单测：manifest 权限门 / precheck 函数在场 / mio.channel.emit 与 send 回调 / 必填配置响应。
class PluginChannelRuntimeTest {

    @TempDir
    lateinit var root: File

    private fun channelManifest(permissions: String = """["http","channel"]""") = """
        {
          "id": "echo_bot",
          "name": "Echo Bot",
          "version": "1.0.0",
          "permissions": $permissions,
          "settings": [
            {"key": "bot_token", "label": "Bot Token", "type": "secret", "required": true},
            {"key": "assistant_id", "label": "绑定助手", "type": "assistant", "required": true}
          ],
          "channel": {
            "poll": "on_poll",
            "send": "on_send",
            "pollIntervalMs": 2000,
            "defaultScope": "per_chat",
            "defaultGroupTrigger": "mention",
            "historyLimit": 30,
            "keywords": ["小助手"]
          }
        }
    """.trimIndent()

    @Test
    fun `声明 channel 缺权限或函数缺席均拒装`() {
        assertFailsWith<PluginException> {
            PluginManifestParser.parse(channelManifest(permissions = """["http"]"""))
        }
        val dir = File(root, "staging/bad").apply { mkdirs() }
        File(dir, "manifest.json").writeText(channelManifest())
        File(dir, "main.js").writeText("function on_poll() {}") // 缺少 on_send
        val manager = PluginManager(File(root, "plugins"))
        val e = assertFailsWith<PluginException> {
            manager.installFrom(dir, emptySet())
        }
        assertTrue(e.message!!.contains("on_send"))
    }

    @Test
    fun `poll 经 mio channel emit 上报且 send 透传出站信封`() = runBlocking {
        var sentReq: PluginHttpRequest? = null
        val http = PluginHttpClient { req ->
            sentReq = req
            PluginHttpResponse(status = 200, ok = true, body = """{"ok":true}""")
        }
        val manager = PluginManager(File(root, "plugins"), httpClient = http)
        val dir = File(root, "staging/ok").apply { mkdirs() }
        File(dir, "manifest.json").writeText(channelManifest())
        File(dir, "main.js").writeText(
            """
            function on_poll() {
              var offset = mio.kv.get("offset") || "0";
              mio.kv.set("offset", "101");
              mio.channel.emit({
                chatType: "group",
                chatId: "-10099",
                messageId: "m1",
                senderId: "u1",
                senderName: "张三",
                text: "@bot 你好(" + offset + ")",
                mentioned: true
              });
            }
            function on_send(out) {
              mio.http.post("https://bot.example/send", {
                token: mio.config.get("bot_token"),
                chatId: out.chatId,
                replyTo: out.replyToMessageId,
                text: out.text
              });
            }
            """.trimIndent(),
        )
        manager.installFrom(dir, emptySet())

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val runtime = PluginChannelRuntime(manager, scope)
            val initial = runtime.descriptors.value.single()
            assertEquals(listOf("Bot Token", "绑定助手"), initial.missingRequiredSettings)

            manager.setConfigValue("echo_bot", "bot_token", "tk-99")
            manager.setConfigValue("echo_bot", "assistant_id", "ast-1")
            val ready = runtime.descriptors.value.single()
            assertTrue(ready.missingRequiredSettings.isEmpty())
            assertEquals(ChannelTargetBinding.Assistant("ast-1"), ready.targetBinding)

            val received = mutableListOf<ChannelInboundMessage>()
            runtime.poll("echo_bot", onEmit = { received += it })
            assertEquals(1, received.size)
            assertEquals(ChannelChatType.GROUP, received[0].chatType)
            assertEquals("-10099", received[0].chatId)
            assertEquals("张三", received[0].senderName)
            assertTrue(received[0].mentioned)
            assertEquals("101", manager.storage.kvGet("echo_bot", "offset"))

            runtime.send(
                "echo_bot",
                ChannelOutboundMessage(chatId = "-10099", replyToMessageId = "m1", text = "收到！"),
            )
            assertEquals("https://bot.example/send", sentReq?.url)
            assertTrue(sentReq?.body.orEmpty().contains("tk-99"))
            assertTrue(sentReq?.body.orEmpty().contains("收到！"))
        } finally {
            scope.cancel()
        }
    }
}
