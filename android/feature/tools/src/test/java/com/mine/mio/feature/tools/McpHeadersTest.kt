package com.mine.mio.feature.tools

import com.mine.mio.core.model.McpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class McpHeadersTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `JSON与键值列表双向编解码跳过空白键且空列表回空串`() {
        var seq = 1L
        val parsed = McpHeaderCodec.parse("""{"Authorization":"Bearer a","X-Env":"prod"}""") { seq++ }
        assertEquals(2, parsed.size)
        assertEquals("Authorization", parsed[0].key)
        assertEquals("Bearer a", parsed[0].value)
        assertEquals("X-Env", parsed[1].key)
        assertEquals("prod", parsed[1].value)

        val encoded = McpHeaderCodec.encode(
            listOf(
                McpHeaderEntry(1L, " Authorization ", " Bearer a "),
                McpHeaderEntry(2L, "   ", "ignored"),
            ),
        )
        assertEquals("""{"Authorization":"Bearer a"}""", encoded)
        assertEquals("", McpHeaderCodec.encode(listOf(McpHeaderEntry(1L, " ", "v"))))
    }

    @Test
    fun `VM键值增改删实时同步headersJson并可落库`() = runTest(dispatcher) {
        val initial = McpServer(
            id = "s1",
            name = "MCP",
            url = "https://mcp.example.com",
            headersJson = """{"Authorization":"Bearer old"}""",
        )
        val repo = FakeMcpServerRepository(listOf(initial))
        val vm = McpServerDetailViewModel(
            repo,
            FakeMcpToolRegistry(),
            FakeToolDescriptionRepository(),
            FakeToolSettingsRepository(),
        )
        vm.load("s1")
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.headers.size)
        val firstId = vm.uiState.value.headers.first().id

        vm.onHeaderValueChange(firstId, "Bearer new\n")
        vm.onAddHeader()
        val secondId = vm.uiState.value.headers.last().id
        vm.onHeaderKeyChange(secondId, "X-Key")
        vm.onHeaderValueChange(secondId, "123")
        assertEquals("""{"Authorization":"Bearer new","X-Key":"123"}""", vm.uiState.value.headersJson)

        vm.onRemoveHeader(firstId)
        assertEquals("""{"X-Key":"123"}""", vm.uiState.value.headersJson)
        assertEquals(1, vm.uiState.value.headers.size)

        vm.onRemoveHeader(secondId)
        assertTrue(vm.uiState.value.headers.isEmpty())
        assertEquals("", vm.uiState.value.headersJson)
    }
}
