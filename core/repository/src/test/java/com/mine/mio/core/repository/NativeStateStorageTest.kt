package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.PartUsageAggRow
import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.database.entity.MessagePartEntity
import com.mine.mio.core.domain.repository.GalleryImageStorage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class NativeStateStorageTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `native_state 含管道符引号换行与 blockOrder 无损往返且落库无 type 标签`() {
        val part = ChatMessagePart.NativeState(
            protocol = "claude",
            originProviderId = "prov|with|pipes\"and\nnewlines",
            originModelId = "claude|sonnet\"4.6\nrev",
            payload = buildJsonObject {
                put("type", "thinking")
                put("thinking", "")
                put("signature", "sig|1\"2\n3+/==")
            },
            blockOrder = listOf("native", "tool", "text"),
        )
        val entity = part.toPartEntity(id = "p0", messageId = "m1", index = 0)
        assertEquals(MessagePartType.NATIVE_STATE, entity.type)
        val storedObj = Json.parseToJsonElement(entity.content).jsonObject
        assertFalse("type" in storedObj, "落库 JSON 应为 untagged，不应写多余 type 字段：${entity.content}")
        assertEquals(part, entity.toPart())
    }

    @Test
    fun `超过 131KB 自动走 BlobStore 分流并无损水合，超过 256KB 打告警日志`() {
        val store = MessagePartBlobStore(File(tempDir, MessagePartBlobStore.DIR_NAME))
        val bigPayload = "E".repeat(NATIVE_STATE_WARN_BYTES + 4_096)
        val part = ChatMessagePart.NativeState(
            protocol = "openai_responses",
            originProviderId = "p-openai",
            originModelId = "o3",
            payload = buildJsonObject {
                put("type", "reasoning")
                put("encrypted_content", bigPayload)
            },
            blockOrder = listOf("native", "text"),
        )

        val sink = CapturingLogSink()
        MineLog.install(sink)
        val entity = try {
            part.toPartEntity(id = "p-big", messageId = "msg-big", index = 0, blobStore = store)
        } finally {
            MineLog.reset()
        }

        assertTrue(entity.content.startsWith(MessagePartBlobStore.SENTINEL_PREFIX))
        assertTrue(entity.content.length < 2_200, "SQLite 哨兵行必须保持紧凑，实际=${entity.content.length}")
        assertTrue(
            sink.lines.any { it.startsWith("W/MessagePart") && it.contains("256 KiB") && it.contains("msg-big") },
            "超过 256 KiB 应打 W/MessagePart 告警：${sink.lines}",
        )
        assertEquals(part, entity.toPart(store))
    }

    @Test
    fun `Blob 文件缺失或 JSON 损坏时安全降级为 null 并打告警不抛异常`() {
        val store = MessagePartBlobStore(File(tempDir, MessagePartBlobStore.DIR_NAME))
        val largePart = ChatMessagePart.NativeState(
            protocol = "claude",
            originProviderId = "p1",
            originModelId = "claude-opus-4-6",
            payload = buildJsonObject { put("encrypted", "X".repeat(MessagePartBlobStore.OVERFLOW_THRESHOLD_CHARS + 512)) },
        )
        val entity = largePart.toPartEntity(id = "p-missing", messageId = "msg-missing", index = 0, blobStore = store)
        val hash = MessagePartBlobStore.extractBlobHash(entity.content)!!
        assertTrue(store.blobFile(hash).delete())

        val sink = CapturingLogSink()
        MineLog.install(sink)
        val missingDecoded = try {
            entity.toPart(store)
        } finally {
            MineLog.reset()
        }
        assertNull(missingDecoded, "缺失 blob 时截断预览解码失败必须返回 null 而不崩溃")
        assertTrue(
            sink.lines.any { it.startsWith("W/MessagePart") && it.contains("msg-missing") },
            "反序列化失败必须记 W/MessagePart 日志：${sink.lines}",
        )

        val corrupt = MessagePartEntity(
            id = "p-corrupt",
            messageId = "msg-corrupt",
            type = MessagePartType.NATIVE_STATE,
            index = 0,
            content = "{not valid json",
        )
        assertNull(corrupt.toPart(store))
    }

    @Test
    fun `previewText、StorageStats 与 MessageSummaryOps 均跳过 native_state 不泄露不误判`() = runBlocking {
        val secretNative = ChatMessagePart.NativeState(
            protocol = "claude",
            originProviderId = "p1",
            originModelId = "m1",
            payload = buildJsonObject { put("secret", "TOP_SECRET_NATIVE_PAYLOAD") },
        )
        assertEquals("", listOf<ChatMessagePart>(secretNative).previewText())
        assertEquals("可见正文", listOf(secretNative, ChatMessagePart.Text("可见正文")).previewText())

        val stats = accumulateStorageStats(
            aggRows = listOf(
                PartUsageAggRow(MessagePartType.NATIVE_STATE, partCount = 3, byteTotal = 99_999L, charTotal = 99_999L, assistantId = "a1", assistantName = "A", assistantAvatar = ""),
            ),
            fileRows = emptyList(),
            gallery = GalleryImageStorage(0, 0L),
        )
        assertEquals(0L, stats.textBytes)
        assertEquals(0L, stats.textCharCount)

        val messageDao = FakeMessageDao(
            listOf(
                MessageEntity(
                    id = "m-native",
                    sessionId = "s1",
                    role = "Assistant",
                    slotId = "m-native",
                    slotOrder = 10_000L,
                    versionIndex = 0,
                    isSelected = true,
                    preview = "",
                    modelId = null,
                    createdAt = 1L,
                ),
            ),
        )
        val partDao = FakeMessagePartDao(messageDao)
        partDao.persistParts("m-native", listOf(secretNative))
        val ops = MessageSummaryOps(messageDao, partDao, object : TransactionRunner {
            override suspend fun <R> run(block: suspend () -> R): R = block()
        })
        val err = assertThrows(IllegalStateException::class.java) {
            runBlocking { ops.unfold("m-native") }
        }
        assertTrue(err.message.orEmpty().contains("不是摘要行"))
    }
}
