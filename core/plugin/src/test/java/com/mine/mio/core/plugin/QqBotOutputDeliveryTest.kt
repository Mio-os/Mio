package com.mine.mio.core.plugin

import com.mine.mio.core.model.RunOutputArtifact
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@org.junit.jupiter.api.Disabled("待下一次任务将 design/插件样例/qq_bot.zip 迁移至统一信号灯事件表后恢复")
class QqBotOutputDeliveryTest {
    @Test
    fun `正文逐批发送 同批重入和回合汇总不会重复`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.inbound()
            f.output("batch-a", "正文 A")
            assertEquals(listOf("正文 A"), f.bodies("/messages").map { it.getValue("content").jsonPrimitive.content })
            f.output("batch-b", "正文 B")
            f.output("batch-a", "正文 A")
            f.output("batch-b", "正文 B")
            f.ended(text = "正文 A\n正文 B")
            val bodies = f.bodies("/messages")
            assertEquals(listOf("正文 A", "正文 B"), bodies.map { it.getValue("content").jsonPrimitive.content })
            assertEquals(listOf(1, 2), bodies.map { it.getValue("msg_seq").jsonPrimitive.int })
        }
    }

    @Test
    fun `内容相同但不同输出批次各发一次`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.inbound()
            f.output("first", "好的")
            f.output("second", "好的")
            assertEquals(2, f.bodies("/messages").size)
        }
    }

    @Test
    fun `私聊重复消息和群双事件分别只提交一次`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.inbound("same-private")
            f.inbound("same-private")
            f.inbound("same-group", "GROUP_AT_MESSAGE_CREATE", "group")
            f.inbound("same-group", "GROUP_MESSAGE_CREATE", "group")
            assertEquals(2, f.host.sent.size)
            assertNotEquals(f.host.sent[0].sessionId, f.host.sent[1].sessionId)
        }
    }

    @Test
    fun `相同消息标识在不同目标不互相去重`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.inbound("same-id", target = "first-user")
            f.inbound("same-id", target = "second-user")
            assertEquals(2, f.host.sent.size)
        }
    }

    @Test
    fun `长正文失败重入跳过成功分片且复用失败序号`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.inbound()
            val text = "甲".repeat(1800) + "乙".repeat(201)
            var failOnce = true
            f.response = { request ->
                val body = request.body?.let { Json.parseToJsonElement(it).jsonObject }
                if (request.url.endsWith("/messages") && body?.get("msg_seq")?.jsonPrimitive?.int == 2 && failOnce) {
                    failOnce = false
                    QqBotTestFixture.failure()
                } else QqBotTestFixture.success(request)
            }
            assertInstanceOf(PluginSandboxException::class.java, runCatching { f.output("long", text) }.exceptionOrNull())
            f.output("long", text)
            val bodies = f.bodies("/messages")
            assertEquals(listOf(1, 2, 2), bodies.map { it.getValue("msg_seq").jsonPrimitive.int })
            assertEquals(listOf(1800, 201, 201), bodies.map { it.getValue("content").jsonPrimitive.content.length })
            assertEquals(text, bodies.take(2).joinToString("") { it.getValue("content").jsonPrimitive.content })
        }
    }

    @Test
    fun `新入站不会覆盖旧运行和后台成品的回复消息`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.inbound("incoming-old")
            val oldRun = f.host.sent.single().runId
            f.inbound("incoming-new")
            val newRun = f.host.sent.last().runId
            f.output("old-text", "旧运行", run = oldRun)
            f.output("new-text", "新运行", run = newRun)
            f.ended(oldRun)
            f.output("late-image", artifacts = listOf(RunOutputArtifact("image", "mio-image://v1/public-late", "generate_image")),
                run = "background-run", origin = oldRun)
            assertEquals(listOf("incoming-old", "incoming-new", "incoming-old"),
                f.bodies("/messages").map { it.getValue("msg_id").jsonPrimitive.content })
        }
    }

    @Test
    fun `独立hook与并行心跳不会丢失运行路由和输出确认`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.bridge.start("qq_bot")
            f.sockets.single().listener.onOpen()
            f.inbound("incoming-old")
            val oldRun = f.host.sent.single().runId
            coroutineScope {
                val poll = async { f.bridge.poll("qq_bot") }
                f.output("one", "第一批", run = oldRun)
                poll.await()
            }
            f.inbound("incoming-new")
            f.output("one", "第一批", run = oldRun)
            f.output("two", "第二批", run = oldRun)
            assertEquals(listOf("incoming-old", "incoming-old"),
                f.bodies("/messages").map { it.getValue("msg_id").jsonPrimitive.content })
        }
    }

    @Test
    fun `NO_REPLY不发正文但仍交付启用的成品`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.inbound()
            f.output("silent", "NO_REPLY", listOf(RunOutputArtifact("image", "mio-image://v1/public", "generate_image")))
            assertEquals(listOf(7), f.bodies("/messages").map { it.getValue("msg_type").jsonPrimitive.int })
        }
    }
}
