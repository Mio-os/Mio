package com.mine.mio.core.repository

import com.mine.mio.core.database.entity.MessageEntity
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.log.MineLog
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// message.role 读侧完备性护栏：逐枚举往返零日志；未知 role 仍回落 Assistant 但必须留 W 日志
class ChatRoleMappingCoverageTest {

    private fun row(role: String): MessageEntity = MessageEntity(
        id = "m1",
        sessionId = "s1",
        role = role,
        slotId = "m1",
        slotOrder = SLOT_STEP,
        versionIndex = 0,
        isSelected = true,
        preview = "正文",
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

    @Test
    fun `忽略大小写解析 role、source 与 receiptPlacement`() {
        val sink = CapturingLogSink()
        MineLog.install(sink)
        try {
            val upperUser = row("USER").copy(source = "  SUBAGENT ", receiptPlacement = "same_run").toDomain()
            assertEquals(ChatRole.User, upperUser.role)
            assertEquals("subagent", upperUser.source)
            assertEquals(com.mine.mio.core.model.ReceiptPlacement.SAME_RUN, upperUser.receiptPlacement)

            val lowerAssistant = row(" assistant ").copy(source = "   ", receiptPlacement = "new_run").toDomain()
            assertEquals(ChatRole.Assistant, lowerAssistant.role)
            assertEquals("user", lowerAssistant.source)
            assertEquals(com.mine.mio.core.model.ReceiptPlacement.NEW_RUN, lowerAssistant.receiptPlacement)

            // 带空白的 '  user  ' 必须同步锁死开场白单轨版本
            val g0 = row("Assistant").copy(id = "g0", slotId = "g", versionIndex = 0, isSelected = true)
            val g1 = row("Assistant").copy(id = "g1", slotId = "g", versionIndex = 1, isSelected = false)
            val uWs = row("  user  ").copy(id = "u_ws", slotId = "u_ws", slotOrder = SLOT_STEP * 2)
            assertEquals(listOf("g0"), buildVersions(listOf(g0, g1, uWs))["g0"])
        } finally {
            MineLog.reset()
        }
        assertTrue(sink.lines.isEmpty(), "合法大小写变体不得触发回落警告：${sink.lines}")
    }
}