package com.mine.minechat.feature.tools

import com.mine.minechat.core.domain.repository.ToolDescriptionRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * [LocalToolsDetailViewModel] 契约单测（纯 JVM，目录与描述仓库全 fake）：
 * load 只收本组本地工具、overrides 首帧回填、描述编辑即时回显 + 300ms 防抖落盘（窗口内连击只落末值）。
 * 脚手架：防抖走虚拟时钟——Main 落 StandardTestDispatcher，viewModelScope 的 delay 与 runTest
 * 共用同一调度器，advanceTimeBy 直接推进防抖窗口。
 * ⚠ 虚拟时钟边界（对 kotlinx-coroutines-test 1.11.0 字节码核对）：恰在目标时刻的任务不执行
 * （须严格早于目标才跑），故「未满」推 299、「已满」推 301。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LocalToolsDetailViewModelTest {

    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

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

    private class FakeDescriptionRepository : ToolDescriptionRepository {
        override val overrides = MutableStateFlow<Map<String, String>>(emptyMap())
        val setCalls = mutableListOf<Pair<String, String>>()
        override suspend fun setOverride(toolName: String, description: String) {
            setCalls += toolName to description
        }
    }

    /** #67 全局开关 fake：null = 缺省；set 落在集合属性上（VM 的展开/固化逻辑由此可断言）。 */
    private class FakeSettingsRepository : com.mine.minechat.core.domain.repository.ToolSettingsRepository {
        override val hanimeCookie = MutableStateFlow("")
        override suspend fun setHanimeCookie(cookie: String) { hanimeCookie.value = cookie }
        override val mcpLongTaskServerIds = MutableStateFlow<Set<String>>(emptySet())
        override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) = Unit
        override val pooledLocalGroups = MutableStateFlow<Set<String>?>(null)
        override suspend fun setPooledLocalGroups(groups: Set<String>) { pooledLocalGroups.value = groups }
        override val residentToolNames = MutableStateFlow<Set<String>?>(null)
        override suspend fun setResidentToolNames(names: Set<String>) { residentToolNames.value = names }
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

    private fun vm(
        catalog: ToolCatalog,
        repo: FakeDescriptionRepository = FakeDescriptionRepository(),
        settings: FakeSettingsRepository = FakeSettingsRepository(),
    ) = LocalToolsDetailViewModel(catalog, repo, settings)

    @Test
    fun `load只收本组且仅本地源的工具`() = runTest(mainDispatcher) {
        val catalog = FakeCatalog(
            listOf(
                tool("t1", "moegirl"),
                tool("t2", "moegirl"),
                tool("h1", "hanime"),
                tool("m1", "moegirl", ToolSource.MCP),
            ),
        )
        val vm = vm(catalog)
        vm.load("moegirl")
        assertEquals(listOf("t1", "t2"), vm.tools.value.map { it.definition.name }, "LOCAL 且 group 匹配才进清单")
        assertTrue(vm.tools.value.all { it.definition.source == ToolSource.LOCAL })
        vm.load("hanime")
        assertEquals(listOf("h1"), vm.tools.value.map { it.definition.name }, "换组加载覆盖旧清单")
    }

    @Test
    fun `overrides流发射即回填覆盖表`() = runTest(mainDispatcher) {
        val repo = FakeDescriptionRepository().apply { overrides.value = mapOf("t1" to "A") }
        val vm = vm(FakeCatalog(emptyList()), repo)
        advanceUntilIdle()
        assertEquals(mapOf("t1" to "A"), vm.overrides.value, "init 读 overrides.first() 回填内存态（进页面即见已存覆盖）")
    }

    @Test
    fun `改后未满300ms已回显但未落盘`() = runTest(mainDispatcher) {
        val repo = FakeDescriptionRepository()
        val vm = vm(FakeCatalog(listOf(tool("t1", "moegirl"))), repo)
        advanceUntilIdle()
        vm.onDescriptionChange("t1", "B")
        assertEquals("B", vm.overrides.value["t1"], "编辑即时回显（不等防抖）")
        advanceTimeBy(299)
        assertTrue(repo.setCalls.isEmpty(), "防抖窗口未满不落盘（避免每键一写）")
    }

    @Test
    fun `300ms内连改X到Z只落末值一次`() = runTest(mainDispatcher) {
        val repo = FakeDescriptionRepository()
        val vm = vm(FakeCatalog(listOf(tool("t1", "moegirl"))), repo)
        advanceUntilIdle()
        vm.onDescriptionChange("t1", "X")
        advanceTimeBy(200)
        vm.onDescriptionChange("t1", "Y")
        advanceTimeBy(200)
        vm.onDescriptionChange("t1", "Z")
        advanceTimeBy(299)
        assertTrue(repo.setCalls.isEmpty(), "末次编辑的窗口未关死前零落盘（X/Y 的写任务均被取消）")
        advanceUntilIdle()
        assertEquals(listOf("t1" to "Z"), repo.setCalls, "连击防抖：只落末值一次")
    }

    @Test
    fun `间隔已满300ms的两次编辑共落两笔`() = runTest(mainDispatcher) {
        val repo = FakeDescriptionRepository()
        val vm = vm(FakeCatalog(listOf(tool("t1", "moegirl"))), repo)
        advanceUntilIdle()
        vm.onDescriptionChange("t1", "A")
        advanceTimeBy(301)
        assertEquals(listOf("t1" to "A"), repo.setCalls, "第一次编辑的窗口已满，先行落盘")
        vm.onDescriptionChange("t1", "B")
        advanceTimeBy(301)
        assertEquals(listOf("t1" to "A", "t1" to "B"), repo.setCalls, "两次编辑互不吞并，各落各的")
    }

    // ---- #67 池子开关：入池（组级）/ 常驻（工具级） ----

    @Test
    fun `入池开关在缺省态先展开全组再增删`() = runTest(mainDispatcher) {
        val catalog = FakeCatalog(listOf(tool("t1", "moegirl"), tool("h1", "hanime")))
        val settings = FakeSettingsRepository()
        val vm = vm(catalog, settings = settings)
        advanceUntilIdle()
        assertEquals(null, settings.pooledLocalGroups.value, "未动开关 = 缺省 null（全组入池）")

        vm.onTogglePooled("hanime", false)
        advanceUntilIdle()
        assertEquals(setOf("moegirl"), settings.pooledLocalGroups.value, "缺省态先展开成全部本地组，再摘掉目标组")

        vm.onTogglePooled("hanime", true)
        advanceUntilIdle()
        assertEquals(setOf("moegirl", "hanime"), settings.pooledLocalGroups.value, "再开即加回")
    }

    @Test
    fun `常驻开关在缺省态先展开默认名录再增删`() = runTest(mainDispatcher) {
        val catalog = FakeCatalog(listOf(tool("moegirl_search", "moegirl")))
        val settings = FakeSettingsRepository()
        val vm = vm(catalog, settings = settings)
        advanceUntilIdle()
        assertEquals(null, settings.residentToolNames.value, "未动开关 = 缺省 null（默认名录）")

        vm.onToggleResident("moegirl_search", true)
        advanceUntilIdle()
        assertEquals(
            com.mine.minechat.core.domain.tool.DEFAULT_RESIDENT_TOOL_NAMES + "moegirl_search",
            settings.residentToolNames.value,
            "缺省态先展开成默认名录，再加进目标工具",
        )

        vm.onToggleResident("moegirl_search", false)
        advanceUntilIdle()
        assertEquals(
            com.mine.minechat.core.domain.tool.DEFAULT_RESIDENT_TOOL_NAMES,
            settings.residentToolNames.value,
            "再关即摘回（显式集合已固化，不会退回 null）",
        )
    }
}
