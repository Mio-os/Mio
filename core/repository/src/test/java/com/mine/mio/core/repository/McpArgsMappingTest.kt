package com.mine.mio.core.repository

import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// mcp_server.args 列编解码契约：写侧 JSON 数组（参数含逗号安全），读侧宽容（旧逗号行/解析失败回退切分）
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
    fun `落库形态是 JSON 数组`() {
        val column = server(listOf("a", "b")).toEntity().args
        assertEquals("""["a","b"]""", column)
    }

    @Test
    fun `空参往返空表`() {
        assertEquals(emptyList<String>(), server(emptyList()).toEntity().toDomain().args)
        assertEquals(emptyList<String>(), server(emptyList()).toEntity().copy(args = "").toDomain().args)
    }
}
