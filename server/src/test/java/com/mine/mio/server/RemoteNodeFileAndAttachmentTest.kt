package com.mine.mio.server

import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.DEFAULT_ASSISTANT_ID
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.InMemoryServerNodeStore
import com.mine.mio.core.server.api.ServerNodeProfile
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.jupiter.api.io.TempDir

// M1~M4 统一节点文件 API、工作区二进制与大文件、云端文档上传端到端回归。
class RemoteNodeFileAndAttachmentTest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    @Test
    fun `M1 remote nodeFiles serves stat, readText, ETag streaming raw, deliverable access, and blocks outside files`(@TempDir tempDir: File) = runBlocking {
        val dataDir = File(tempDir, "server-data")
        val outsideDir = File(tempDir, "outside").apply { mkdirs() }
        val secretFile = File(outsideDir, "secret.txt").apply { writeText("TOP_SECRET") }
        val deliveredHostFile = File(outsideDir, "script.py").apply { writeText("print('hello cloud deliverable')\n") }

        val token = "node-file-m1-token"
        val options = ServerLaunchOptions(
            dataDir = dataDir,
            host = "127.0.0.1",
            port = 0,
            explicitToken = token,
            explicitName = "LinuxFileNode",
        )

        HeadlessMioServer.start(options).use { server ->
            val workenvFile = File(dataDir, "files/workenv/demo/app.kt").apply {
                parentFile.mkdirs()
                writeText("fun main() = println(\"hi\")\n")
            }
            val binaryBytes = byteArrayOf(0x00, 0x01, 0x7F, -0x80, 0x50, 0x4B, 0x03, 0x04, 0x11, 0x22, 0x33)
            val binaryFile = File(dataDir, "files/upload/archive.bin").apply {
                parentFile.mkdirs()
                writeBytes(binaryBytes)
            }

            // 模拟云端 direct-access 会话通过 present 工具交付了一个宿主机外部脚本
            val sessions = server.koin.get<SessionRepository>()
            val messages = server.koin.get<MessageRepository>()
            sessions.upsert(ChatSession(id = "sess-file", assistantId = DEFAULT_ASSISTANT_ID, title = "文件测试"))
            messages.appendUser("sess-file", "u1", listOf(ChatMessagePart.Text("写个脚本")))
            messages.appendAssistant(
                sessionId = "sess-file",
                id = "a1",
                parts = listOf(
                    ChatMessagePart.Text("已交付"),
                    ChatMessagePart.Deliverable(
                        path = "file://" + deliveredHostFile.absolutePath,
                        description = "演示脚本",
                    ),
                ),
                modelId = null,
            )

            val node = ServerNodeProfile(
                id = "node-file",
                name = "LinuxFileNode",
                baseUrl = "http://127.0.0.1:${server.actualPort()}",
                token = token,
            )
            val router = BackendRouter(
                localClientLazy = lazy { error("should not touch local backend") },
                nodeStore = InMemoryServerNodeStore(listOf(node)),
                cacheRoot = File(tempDir, "remote-cache"),
                httpClientProvider = { http },
            )
            try {
                assertTrue(router.switchToRemote(node).isSuccess)
                val files = router.socket.assets.nodeFiles
                assertEquals("node-file", files.scopeNodeId)

                // 1. workenv 内源码文件：stat + readText + openLocalCopy（含二次 ETag 304 复用）
                val ktUri = "file://" + workenvFile.absolutePath
                val ktStat = files.stat(ktUri)
                assertNotNull(ktStat)
                assertEquals("app.kt", ktStat.name)
                assertTrue(ktStat.isText)
                assertEquals(workenvFile.length(), ktStat.sizeBytes)

                val ktText = files.readText(ktUri)
                assertNotNull(ktText)
                assertTrue(ktText.text.contains("println(\"hi\")"))
                assertFalse(ktText.truncated)

                val cached1 = files.openLocalCopy(ktUri)
                assertNotNull(cached1)
                assertEquals(workenvFile.readText(), cached1.readText())
                val mtimeBefore = cached1.lastModified()
                val cached2 = files.openLocalCopy(ktUri)
                assertNotNull(cached2)
                assertEquals(mtimeBefore, cached2.lastModified(), "ETag 304 should reuse cached file without rewriting")

                // 2. 二进制文件：isText = false，readText 返回 null，openLocalCopy 逐字节无损
                val binUri = "file://" + binaryFile.absolutePath
                val binStat = files.stat(binUri)
                assertNotNull(binStat)
                assertFalse(binStat.isText)
                assertNull(files.readText(binUri))
                val binCopy = files.openLocalCopy(binUri)
                assertNotNull(binCopy)
                assertContentEquals(binaryBytes, binCopy.readBytes())

                // 3. 已登记交付物（即使在工作区外，如 --direct-access 交付的脚本）：可正常 stat 与 readText
                val deliveredUri = "file://" + deliveredHostFile.absolutePath
                val delivStat = files.stat(deliveredUri)
                assertNotNull(delivStat)
                assertTrue(delivStat.isText)
                assertEquals("print('hello cloud deliverable')\n", files.readText(deliveredUri)?.text)

                // 4. 未授权、未交付的宿主机外部文件：一律拒绝（返回 null）
                val secretUri = "file://" + secretFile.absolutePath
                assertNull(files.stat(secretUri))
                assertNull(files.readText(secretUri))
                assertNull(files.openLocalCopy(secretUri))

                // 5. M3 工作区二进制无损导出 + 云端窗口化大文件分页读
                val env = router.socket.assets.workEnvs.create("m3-env")
                val rawBinary = ByteArray(4096) { i -> ((i * 31) and 0xFF).toByte() }
                val importedBin = router.socket.assets.workEnvFiles.importFile(env.id, "", "payload.bin", rawBinary)
                assertNotNull(importedBin)
                val exportedDest = File(tempDir, "exported-payload.bin")
                assertTrue(router.socket.assets.workEnvFiles.exportTo(env.id, importedBin, exportedDest))
                assertContentEquals(rawBinary, exportedDest.readBytes())

                val bigText = (1..2200).joinToString("\n") { "line-$it-content" }
                assertTrue(router.socket.assets.workEnvFiles.writeText(env.id, "big.log", bigText))
                val windowed = router.socket.assets.workEnvFiles.openWindowed(env.id, "big.log")
                assertNotNull(windowed)
                try {
                    assertEquals(2200, windowed.lineCount)
                    assertEquals(listOf("line-1-content", "line-2-content"), windowed.readLines(0, 2))
                    assertEquals(listOf("line-1501-content", "line-1502-content"), windowed.readLines(1500, 1502))
                } finally {
                    windowed.close()
                }

                // 6. M4 云端文档流式上传 + 应用内文档库隔离 + 经统一 NodeFileRepository 回读
                val docContent = "# Cloud Spec\nM4 streaming document upload OK.\n"
                val stored = router.socket.assets.attachments.storeDocument("spec.md", docContent.byteInputStream(Charsets.UTF_8))
                assertNotNull(stored)
                assertEquals("spec.md", stored.name)
                assertEquals(docContent.toByteArray(Charsets.UTF_8).size.toLong(), stored.sizeBytes)
                val listed = router.socket.assets.attachments.listDocuments()
                assertTrue(listed.any { it.url == stored.url && it.sizeBytes == stored.sizeBytes })
                assertEquals(docContent, router.socket.assets.nodeFiles.readText(stored.url)?.text)
            } finally {
                router.current.close()
            }
        }
    }
}
