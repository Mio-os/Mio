package com.mine.minechat.feature.tools

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [LocalToolsViewModel] 契约单测（纯 JVM，工具目录全 fake）：
 * 只认 LOCAL 源工具、按 group 聚合成「工具集」（一组一行）、同组工具齐集、空目录空列表。
 * VM 无 viewModelScope（构造即算完，纯同步），免 Main 调度器脚手架。
 */
class LocalToolsViewModelTest {

    private class FakeCatalog(private val tools: List<Tool>) : ToolCatalog {
        override fun all(): List<Tool> = tools
        override fun findByName(name: String): Tool? = TODO()
        override suspend fun refreshMCP(serverIds: List<String>) {
            TODO()
        }
    }

    private class FakeTool(override val definition: ToolDefinition) : Tool {
        override suspend fun invoke(arguments: JsonObject): ToolResultContent = TODO()
    }

    private fun tool(name: String, group: String, source: ToolSource = ToolSource.LOCAL) = FakeTool(
        ToolDefinition(
            name = name,
            description = "desc-$name",
            inputSchema = JsonObject(emptyMap()),
            source = source,
            group = group,
        ),
    )

    @Test
    fun `混入MCP源工具时工具集只收本地源`() {
        val vm = LocalToolsViewModel(
            FakeCatalog(
                listOf(
                    tool("moegirl_search", "moegirl"),
                    tool("moegirl_read", "moegirl"),
                    tool("remote_fetch", "moegirl", ToolSource.MCP),
                ),
            ),
        )
        val set = vm.toolSets.single()
        assertEquals(
            listOf("moegirl_search", "moegirl_read"),
            set.tools.map { it.definition.name },
            "MCP 源工具不进本地工具页（先按来源过滤再聚合）",
        )
        assertTrue(set.tools.all { it.definition.source == ToolSource.LOCAL })
    }

    @Test
    fun `两个不同组恰聚两个工具集且id等于各自组名`() {
        val vm = LocalToolsViewModel(
            FakeCatalog(
                listOf(
                    tool("moegirl_search", "moegirl"),
                    tool("hanime_query", "hanime"),
                ),
            ),
        )
        assertEquals(2, vm.toolSets.size, "一组一行：不同组各自成集")
        assertEquals(setOf("moegirl", "hanime"), vm.toolSets.map { it.id }.toSet(), "ToolSet.id 即组 id（详情页按组寻址）")
    }

    @Test
    fun `同组三个工具聚合进同一工具集`() {
        val vm = LocalToolsViewModel(
            FakeCatalog(
                listOf(
                    tool("t1", "moegirl"),
                    tool("t2", "moegirl"),
                    tool("t3", "moegirl"),
                ),
            ),
        )
        val set = vm.toolSets.single()
        assertEquals("moegirl", set.id)
        assertEquals(listOf("t1", "t2", "t3"), set.tools.map { it.definition.name }, "组内工具全聚合不丢")
    }

    @Test
    fun `空目录得空工具集列表`() {
        val vm = LocalToolsViewModel(FakeCatalog(emptyList()))
        assertTrue(vm.toolSets.isEmpty(), "无工具即无工具集（空态页面）")
    }
}
