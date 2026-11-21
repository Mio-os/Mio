package com.mine.minechat.feature.automation

import com.mine.minechat.core.model.ChatSession
import java.time.Instant
import java.time.ZoneOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AutomationScopeSessionRowsTest {
    @Test
    fun `多条空标题会话有名称 时间和各自的 ID`() {
        val time = Instant.parse("2026-11-18T02:24:31Z").toEpochMilli()
        val sessions = listOf(
            ChatSession("s1", "", createdAt = time, updatedAt = time),
            ChatSession("s2", " ", createdAt = time + 2_000, updatedAt = time + 2_000),
            ChatSession("s3", "周报", createdAt = time, updatedAt = time),
        )
        val rows = scopeSessionRows(sessions, "新聊天", ZoneOffset.ofHours(8))

        assertEquals(listOf("s1", "s2", "s3"), rows.map { it.id })
        assertEquals(listOf("新聊天", "新聊天", "周报"), rows.map { it.title })
        assertEquals("2026-11-18 10:24", rows.first().activityTime)
        assertEquals("2026-11-18 10:24:31", rows.first().creationTime)
        assertNotEquals(rows[0].creationTime, rows[1].creationTime)
        assertNull(rows.last().creationTime)
    }
}
