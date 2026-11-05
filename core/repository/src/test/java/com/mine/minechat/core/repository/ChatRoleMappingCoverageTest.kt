package com.mine.minechat.core.repository

import com.mine.minechat.core.database.entity.MessageEntity
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.log.MineLog
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// message.role 读侧完备性护栏：逐枚举往返零日志；未知 role 仍回落 Assistant 但必须留 W 日志
class ChatRoleMappingCoverageTest {

    private fun row(role: String): MessageEntity = MessageEntity(
        id = "m1",
        sessionId = "s1",
        role = role,
        parentId = null,
        swipeGroupId = "m1",
        versionIndex = 0,
        isSelected = true,
        content = "正文",
        modelId = null,
        createdAt = 1L,
    )

    @Test
    fun `每个 ChatRole 都能原样读回且不触发回落日志`() {
        val sink = CapturingLogSink()
        MineLog.install(sink)
        try {
            for (role in ChatRole.values()) {
                assertEquals(
                    role,
                    row(role.name).toDomain().role,
                    "role='${role.name}' 读回后不是它自己：读侧缺这个分支，落进了静默默认",
                )
            }
        } finally {
            MineLog.reset()
        }
        assertTrue(sink.lines.isEmpty(), "已知 role 不该走回落分支，却记了日志：${sink.lines}")
    }

    @Test
    fun `未知 role 值仍回落 Assistant 但留下 W 日志`() {
        val sink = CapturingLogSink()
        MineLog.install(sink)
        try {
            assertEquals(
                ChatRole.Assistant,
                row("System").toDomain().role,
                "回落目标变了：对外行为必须保持 Assistant",
            )
        } finally {
            MineLog.reset()
        }

        assertEquals(1, sink.lines.size, "未知 role 应恰好记一行 W：${sink.lines}")
        val line = sink.lines.single()
        assertTrue(line.startsWith("W/ChatRole"), "级别/标签不符：$line")
        assertTrue(line.contains("System"), "日志缺原始列值线索：$line")
        assertTrue(line.contains("m1"), "日志缺 message.id 线索：$line")
    }
}