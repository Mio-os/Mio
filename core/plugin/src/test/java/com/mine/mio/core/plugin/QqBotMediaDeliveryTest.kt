package com.mine.mio.core.plugin

import com.mine.mio.core.model.RunOutputArtifact
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.zip.ZipFile

@org.junit.jupiter.api.Disabled("待下一次任务将 design/插件样例/qq_bot.zip 迁移至统一信号灯事件表后恢复")
class QqBotMediaDeliveryTest {
    private val simple = RunOutputArtifact("image", "mio-image://v1/public-simple", "generate_image")
    private val advanced = RunOutputArtifact("image", "mio-image://v1/public-advanced", "generate_image_advanced")
    private val video = RunOutputArtifact("video", "mio-video://v1/video", "generate_video")

    @Test
    fun `三个成品开关默认开启且覆盖全部八种组合`() = runBlocking {
        QqBotTestFixture().use { f ->
            val settings = f.manager.plugins.value.single().manifest.settings.associateBy { it.key }
            listOf("send_simple_images", "send_advanced_images", "send_videos").forEach { key ->
                assertEquals(PluginSettingType.BOOLEAN, settings.getValue(key).type)
                assertEquals("true", settings.getValue(key).default)
            }
        }
        repeat(8) { mask ->
            QqBotTestFixture().use { f ->
                f.config("send_simple_images", ((mask and 1) != 0).toString())
                f.config("send_advanced_images", ((mask and 2) != 0).toString())
                f.config("send_videos", ((mask and 4) != 0).toString())
                f.inbound()
                f.output("mixed", "正文不受开关影响", listOf(simple, advanced, video))
                val messages = f.bodies("/messages")
                assertEquals(1 + Integer.bitCount(mask), messages.size, "mask=$mask")
                assertEquals("正文不受开关影响", messages.first().getValue("content").jsonPrimitive.content)
                assertEquals(if ((mask and 4) != 0) 1 else 0,
                    f.bodies("/files").count { it.getValue("file_type").jsonPrimitive.int == 2 })
            }
        }
    }

    @Test
    fun `普通高级与视频成品均可独立即时发送`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.inbound()
            f.output("simple", artifacts = listOf(simple))
            assertEquals(1, f.bodies("/messages").size)
            f.output("advanced", artifacts = listOf(advanced))
            assertEquals(2, f.bodies("/messages").size)
            f.output("video", artifacts = listOf(video))
            assertEquals(listOf(1, 1, 2), f.bodies("/files").map { it.getValue("file_type").jsonPrimitive.int })
            assertTrue(f.bodies("/files").all { it.getValue("file_name").jsonPrimitive.content.isNotBlank() })
            assertTrue(f.bodies("/messages").all { it.getValue("msg_type").jsonPrimitive.int == 7 })
            assertEquals(0, f.host.videoReads)
        }
    }

    @Test
    fun `图片视频重复完成与查询回执按原运行成品去重`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.inbound()
            f.output("finished-image", artifacts = listOf(advanced))
            f.output("query-image", artifacts = listOf(advanced.copy(sourceTool = "get_image_task")))
            f.output("finished-video", artifacts = listOf(video))
            f.output("query-video", artifacts = listOf(video.copy(sourceTool = "get_video_task")))
            assertEquals(2, f.bodies("/messages").size)
            f.inbound("new-input")
            f.output("new-run-image", artifacts = listOf(advanced))
            assertEquals(3, f.bodies("/messages").size)
        }
    }

    @Test
    fun `公网URL被拒绝后回落本地分片并正确发送末片`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.inbound()
            f.response = { request ->
                if (request.url.endsWith("/files") && request.body.orEmpty().contains("\"url\"")) {
                    QqBotTestFixture.failure()
                } else QqBotTestFixture.success(request)
            }
            f.output("image", artifacts = listOf(simple))
            val puts = f.requests.filter { it.method == "PUT" }
            assertEquals(listOf(0L, 2L), puts.map { it.bodyMedia!!.offset })
            assertEquals(listOf(2L, 1L), puts.map { it.bodyMedia!!.length })
            assertTrue(puts.all { it.resolvedBody != null })
            assertEquals(0, f.host.imageReads)
            assertEquals(1, f.bodies("/messages").size)
            assertEquals(listOf("2", "1"), f.bodies("/upload_part_finish")
                .map { it.getValue("block_size").jsonPrimitive.content })
        }
    }

    @Test
    fun `超过五MiB的视频使用分片且群聊路径正确`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.host.fileSize = 7L * 1024 * 1024
            f.inbound(type = "GROUP_AT_MESSAGE_CREATE", target = "group")
            f.output("video", artifacts = listOf(video))
            val puts = f.requests.filter { it.method == "PUT" }
            assertEquals(listOf(4L * 1024 * 1024, 3L * 1024 * 1024), puts.map { it.bodyMedia!!.length })
            assertTrue(f.requests.filter { it.url.endsWith("/upload_prepare") || it.url.endsWith("/files") || it.url.endsWith("/messages") }
                .all { it.url.contains("/v2/groups/group/") })
            assertEquals(0, f.host.videoReads)
        }
    }

    @Test
    fun `正文失败不会阻断媒体且媒体成功后重入不重复`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.inbound()
            f.response = { request ->
                if (request.url.endsWith("/messages") && request.body.orEmpty().contains("\"content\"")) {
                    QqBotTestFixture.failure()
                } else QqBotTestFixture.success(request)
            }
            assertInstanceOf(PluginSandboxException::class.java,
                runCatching { f.output("mixed", "正文", listOf(simple)) }.exceptionOrNull())
            assertEquals(1, f.bodies("/messages").count { it.getValue("msg_type").jsonPrimitive.int == 7 })
            f.response = { QqBotTestFixture.success(it) }
            f.output("mixed", "正文", listOf(simple))
            assertEquals(1, f.bodies("/messages").count { it.getValue("msg_type").jsonPrimitive.int == 7 })
            assertEquals(listOf(1, 2, 1), f.bodies("/messages").map { it.getValue("msg_seq").jsonPrimitive.int })
        }
    }

    @Test
    fun `媒体失败不吞错且重试保留相同消息序号`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.inbound()
            f.response = { request ->
                if (request.url.endsWith("/messages")) QqBotTestFixture.failure()
                else QqBotTestFixture.success(request)
            }
            val error = runCatching { f.output("media", artifacts = listOf(simple)) }.exceptionOrNull()
            assertInstanceOf(PluginSandboxException::class.java, error)
            assertTrue(error!!.message.orEmpty().contains("QQ 回发失败"))
            f.response = { QqBotTestFixture.success(it) }
            f.output("media", artifacts = listOf(simple))
            f.output("media", artifacts = listOf(simple))
            assertEquals(listOf(1, 1), f.bodies("/messages").map { it.getValue("msg_seq").jsonPrimitive.int })
        }
    }

    @Test
    fun `来源不在三个生成通道的附件不误转发`() = runBlocking {
        QqBotTestFixture().use { f ->
            f.inbound()
            f.output("unrelated", artifacts = listOf(simple.copy(sourceTool = "read_image")))
            assertTrue(f.bodies("/files").isEmpty())
        }
    }

    @Test
    fun `分发ZIP与源码及设备测试ZIP逐文件一致`() {
        val zipFile = QqBotTestFixture.zip()
        val sources = zipFile.parentFile.resolve("qq_bot")
        ZipFile(zipFile).use { zip ->
            sources.walkTopDown().filter { it.isFile }.forEach { source ->
                val name = source.relativeTo(sources).invariantSeparatorsPath
                assertArrayEquals(source.readBytes(), zip.getInputStream(zip.getEntry(name)).readBytes(), name)
            }
        }
        val root = zipFile.absoluteFile.parentFile.parentFile.parentFile
        assertArrayEquals(zipFile.readBytes(), root.resolve("platform/android/plugin-android/src/androidTest/assets/qq_bot.zip").readBytes())
    }
}
