package com.mine.mio.core.session

import com.mine.mio.core.model.session.SessionEventDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

// 验证硬连接清理：deleteSession 同步移除会话活动日志与历史轮转段，且不影响其他会话日志。
class JsonlSessionLogDeleteTest {

    @Test
    fun `deleteSession 删除目标会话全部 jsonl 且保留其余会话`() = runBlocking {
        val root = Files.createTempDirectory("session-log-del").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val log = JsonlSessionLog(root, scope)
            log.append(SessionEventDraft("s-del", "turn/start", JsonObject(emptyMap())))
            log.append(SessionEventDraft("s-keep", "turn/start", JsonObject(emptyMap())))
            delay(150)

            val rotated = File(root, "s-del.1.jsonl").apply { writeText("{}\n") }
            assertTrue(File(root, "s-del.jsonl").isFile)
            assertTrue(rotated.isFile)
            assertTrue(File(root, "s-keep.jsonl").isFile)

            log.deleteSession("s-del")
            delay(150)

            assertFalse(File(root, "s-del.jsonl").exists())
            assertFalse(rotated.exists())
            assertTrue(File(root, "s-keep.jsonl").isFile)
            log.close()
        } finally {
            scope.cancel()
        }
    }
}
