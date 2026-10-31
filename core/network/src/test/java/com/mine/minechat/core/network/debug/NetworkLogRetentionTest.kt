package com.mine.minechat.core.network.debug

import com.mine.minechat.core.model.NetworkLogEntry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [trimNetworkLogs] 3 例：条数上限 / 正文总预算从最旧挤 / 单条超预算仍保留（永不空表）。
 * 采集端单条上限 1M 字符后，条数单独封顶会到 100MB 级 ⇒ 总预算是真正的内存上界。
 */
class NetworkLogRetentionTest {

    private fun entry(id: Int, chars: Int) = NetworkLogEntry(
        id = id.toString(),
        timestamp = id.toLong(),
        method = "POST",
        url = "https://api.example.com/chat",
        requestBody = "x".repeat(chars),
    )

    @Test
    fun `条数上限_只留最新 50 条`() {
        val list = (0 until 60).map { entry(it, 10) } // 新在前
        val trimmed = trimNetworkLogs(list)
        assertEquals(MaxEntries, trimmed.size)
        assertEquals("0", trimmed.first().id)
        assertEquals("49", trimmed.last().id)
    }

    @Test
    fun `正文总预算超线_从最旧的挤且总量达标`() {
        // 每条 100 万字符，预算 800 万 ⇒ 只能留 8 条
        val list = (0 until 12).map { entry(it, NetworkLogEntry.REQUEST_BODY_MAX_CHARS) }
        val trimmed = trimNetworkLogs(list)
        assertEquals(8, trimmed.size)
        assertTrue(trimmed.sumOf { it.requestBody!!.length } <= MaxTotalBodyChars)
        assertEquals("0", trimmed.first().id, "最新那条必须保留")
        assertEquals("7", trimmed.last().id)
    }

    @Test
    fun `单条就超预算_仍保留该条不空表`() {
        val huge = entry(0, MaxTotalBodyChars + 1)
        val trimmed = trimNetworkLogs(listOf(huge))
        assertEquals(listOf(huge), trimmed)
    }

    @Test
    fun `响应体与请求体共用同一本正文预算`() {
        // 每条 100 万请求体 + 50 万响应体 = 150 万 ⇒ 800 万预算只留 5 条（响应体不进账就会多留一倍）
        val list = (0 until 10).map { i ->
            NetworkLogEntry(
                id = i.toString(),
                timestamp = i.toLong(),
                method = "POST",
                url = "https://api.example.com/chat",
                requestBody = "x".repeat(NetworkLogEntry.REQUEST_BODY_MAX_CHARS),
                responseBody = "y".repeat(NetworkLogEntry.RESPONSE_BODY_MAX_CHARS),
            )
        }
        val trimmed = trimNetworkLogs(list)
        assertEquals(5, trimmed.size)
        assertEquals("0", trimmed.first().id, "最新那条必须保留")
        assertTrue(trimmed.sumOf { bodyCharsOf(it) } <= MaxTotalBodyChars)
    }
}
