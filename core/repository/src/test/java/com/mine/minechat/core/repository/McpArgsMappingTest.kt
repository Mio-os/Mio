package com.mine.minechat.core.repository

import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.McpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * `mcp_server.args` 列编解码契约（2026-11-03）：写侧 JSON 数组（参数含逗号安全——
 * 旧逗号拼接把 `--filter=a,b` 一刀两断过）；读侧宽容（旧逗号行不迁移、解析失败回退切分）。
 * 与 modalities/abilities 的逗号切分不同源：那是枚举 name 恒无逗号，这里是自由文本。
 */
class McpArgsMappingTest {

    private fun server(args: List<String>) = McpServer(
        id = "m1",
        name = "stdio 桥",
        transport = McpTransport.STDIO,
        command = "uvx",
        args = args,
    )

    @Test
    fun `含逗号参数往返不拆错`() {
        val args = listOf("--filter=a,b", "--verbose")
        val roundTrip = server(args).toEntity(sortOrder = 0, createdAt = 1L, updatedAt = 2L).toDomain()
        assertEquals(args, roundTrip.args, "参数含逗号必须整存整取")
    }

    @Test
    fun `落库形态是 JSON 数组而非逗号拼接`() {
        val column = server(listOf("a", "b")).toEntity().args
        assertEquals("""["a","b"]""", column, "写侧必须是 JSON 数组（旧逗号格式就此停写）")
    }

    @Test
    fun `旧逗号格式行宽容读回切分`() {
        val entity = server(emptyList()).toEntity().copy(args = "--config, --verbose")
        assertEquals(listOf("--config", "--verbose"), entity.toDomain().args)
    }

    @Test
    fun `空参往返空表`() {
        assertEquals(emptyList<String>(), server(emptyList()).toEntity().toDomain().args)
        // 旧行空串同样读空表
        assertEquals(emptyList<String>(), server(emptyList()).toEntity().copy(args = "").toDomain().args)
    }
}
