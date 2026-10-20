package com.mine.minechat.feature.regex

import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RegexScript
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * [RegexViewModel] 契约单测（纯 JVM，仓库全 fake，StRegexMapper 真实现）：
 * 三入口互斥归属（presetId > groupId > ownerAssistantId）与数据源切换（flatMapLatest）、
 * 新建默认名/作用域随入口、导入脚本归属覆写、启停取反（WhileSubscribed 需先订阅）。
 * 脚手架：Main 落 UnconfinedTestDispatcher（viewModelScope 即时执行）；
 * uiState 是 WhileSubscribed stateIn——断言前用 backgroundScope 订阅打开上游。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RegexViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeRegexRepository : RegexRepository {
        override val globalScripts = MutableStateFlow<List<RegexScript>>(emptyList())
        private val presetFlows = mutableMapOf<String, MutableStateFlow<List<RegexScript>>>()
        private val groupFlows = mutableMapOf<String, MutableStateFlow<List<RegexScript>>>()
        private val ownerFlows = mutableMapOf<String, MutableStateFlow<List<RegexScript>>>()
        val upserts = mutableListOf<RegexScript>()
        fun presetFlow(id: String) = presetFlows.getOrPut(id) { MutableStateFlow(emptyList<RegexScript>()) }
        fun groupFlow(id: String) = groupFlows.getOrPut(id) { MutableStateFlow(emptyList<RegexScript>()) }
        fun ownerFlow(id: String) = ownerFlows.getOrPut(id) { MutableStateFlow(emptyList<RegexScript>()) }
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = ownerFlow(assistantId)
        override fun observeByPreset(presetId: String): Flow<List<RegexScript>> = presetFlow(presetId)
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = groupFlow(groupId)
        override suspend fun getByPreset(presetId: String): List<RegexScript> = TODO()
        override suspend fun getById(id: String): RegexScript? = TODO()
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = TODO()
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = TODO()
        override suspend fun upsert(script: RegexScript) { upserts += script }
        override suspend fun delete(id: String) { TODO() }
    }

    private class FakeRegexGroupRepository : RegexGroupRepository {
        override val groupsWithCount = MutableStateFlow<List<RegexGroup>>(emptyList())
        val stored = mutableMapOf<String, RegexGroup>()
        override suspend fun getById(id: String): RegexGroup? = stored[id]
        override suspend fun create(name: String): String = TODO()
        override suspend fun rename(id: String, name: String) { TODO() }
        override suspend fun delete(id: String) { TODO() }
    }

    private fun script(id: String, disabled: Boolean = false) =
        RegexScript(id = id, name = id, findRegex = "f-$id", disabled = disabled)

    /** 打开 WhileSubscribed 订阅（stateIn 无订阅者时 uiState.value 停在初值）。 */
    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: RegexViewModel) =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }

    @Test
    fun `预设入口走预设流且preset压过group`() = runTest {
        val repo = FakeRegexRepository().apply {
            presetFlow("p1").value = listOf(script("ps1"), script("ps2"))
            groupFlow("g1").value = listOf(script("gs1"))
        }
        val vm = RegexViewModel(repo, FakeRegexGroupRepository())
        subscribe(vm)
        vm.load(ownerAssistantId = null, presetId = "p1", groupId = null)
        assertEquals(RegexLevel.PRESET, vm.uiState.value.level)
        assertEquals(listOf("ps1", "ps2"), vm.uiState.value.scripts.map { it.id }, "数据来自 observeByPreset")
        vm.load(null, "p1", "g1") // 预设与组同传：互斥优先级 presetId > groupId
        assertEquals(RegexLevel.PRESET, vm.uiState.value.level, "presetId 非空即预设入口，groupId 不再分岔")
        assertEquals(listOf("ps1", "ps2"), vm.uiState.value.scripts.map { it.id }, "组流数据不得混入预设入口")
    }

    @Test
    fun `组入口层级组名回填缺失回空`() = runTest {
        val groupRepo = FakeRegexGroupRepository().apply { stored["g1"] = RegexGroup(id = "g1", name = "我的组") }
        val vm = RegexViewModel(FakeRegexRepository(), groupRepo)
        subscribe(vm)
        vm.load(null, null, "g1")
        assertEquals(RegexLevel.GROUP, vm.uiState.value.level)
        assertEquals("我的组", vm.uiState.value.groupName, "组名作详情页标题回填")
        vm.load(null, null, "ghost")
        assertEquals(RegexLevel.GROUP, vm.uiState.value.level)
        assertEquals("", vm.uiState.value.groupName, "组已不存在回空串标题不崩")
    }

    @Test
    fun `新建空白名回落默认名归属随入口`() = runTest {
        val repo = FakeRegexRepository()
        // 组详情入口：GLOBAL 作用域 + 绑当前组
        val groupVm = RegexViewModel(repo, FakeRegexGroupRepository())
        groupVm.load(null, null, "g9")
        var groupCreatedId = ""
        groupVm.onCreate("  ") { groupCreatedId = it }
        val inGroup = repo.upserts.single()
        assertEquals("新建脚本", inGroup.name, "空白名回落默认名（对齐 MR）")
        assertEquals(RegexScope.GLOBAL, inGroup.scope, "组详情入口建的仍是全局脚本")
        assertEquals("g9", inGroup.groupId)
        assertNull(inGroup.ownerAssistantId)
        assertNull(inGroup.presetId)
        assertTrue(groupCreatedId.isNotBlank(), "onCreated 回传新 id 供进编辑器")
        // 助手入口：SCOPED + owner 绑定
        repo.upserts.clear()
        val assistantVm = RegexViewModel(repo, FakeRegexGroupRepository())
        assistantVm.load("a1", null, null)
        assistantVm.onCreate("  ") {}
        val inAssistant = repo.upserts.single()
        assertEquals(RegexScope.SCOPED, inAssistant.scope, "助手入口建助手私有脚本")
        assertEquals("a1", inAssistant.ownerAssistantId)
        assertNull(inAssistant.groupId)
        assertNull(inAssistant.presetId)
        // 全局入口（未绑路由参数）：三归属键全 null
        repo.upserts.clear()
        val globalVm = RegexViewModel(repo, FakeRegexGroupRepository())
        globalVm.onCreate("  ") {}
        val inGlobal = repo.upserts.single()
        assertNull(inGlobal.ownerAssistantId, "全局入口三归属键全 null")
        assertNull(inGlobal.presetId)
        assertNull(inGlobal.groupId)
        assertEquals(RegexScope.GLOBAL, inGlobal.scope)
    }

    @Test
    fun `导入ST正则逐条落库归属随当前入口`() = runTest {
        val repo = FakeRegexRepository()
        val vm = RegexViewModel(repo, FakeRegexGroupRepository())
        vm.load(null, "p1", null) // 预设入口导入
        val root = Json.parseToJsonElement(
            """
            {"regex_scripts": [
                {"scriptName": "脚本一", "findRegex": "a+"},
                {"scriptName": "脚本二", "findRegex": "b+", "placement": [2, 6]}
            ]}
            """.trimIndent()
        )
        vm.onImport(root, "回退名")
        assertEquals(2, repo.upserts.size, "一个文件多条脚本逐条 upsert")
        repo.upserts.forEach { s ->
            assertEquals("p1", s.presetId, "导入归属三键被 copy 成当前 ownership")
            assertNull(s.ownerAssistantId)
            assertNull(s.groupId)
            assertEquals(RegexScope.PRESET, s.scope, "作用域随入口覆写")
        }
        assertEquals(listOf("脚本一", "脚本二"), repo.upserts.map { it.name }, "StRegexMapper 真实现解析 scriptName")
    }

    @Test
    fun `启停取反回写未知id不落库`() = runTest {
        val repo = FakeRegexRepository().apply {
            groupFlow("g1").value = listOf(script("s1"), script("s2", disabled = true))
        }
        val vm = RegexViewModel(repo, FakeRegexGroupRepository())
        subscribe(vm) // uiState 为 WhileSubscribed：不订阅 scripts 停空，取反早退
        vm.load(null, null, "g1")
        vm.onToggleDisabled("s1")
        val saved = repo.upserts.single()
        assertEquals("s1", saved.id)
        assertTrue(saved.disabled, "启用脚本取反回写为禁用")
        vm.onToggleDisabled("s2")
        assertFalse(repo.upserts[1].disabled, "已禁用的再取反恢复启用")
        vm.onToggleDisabled("ghost")
        assertEquals(2, repo.upserts.size, "列表中不存在的 id 不产空 upsert")
    }

    @Test
    fun `入口切换换数据源旧流不再回流`() = runTest {
        val repo = FakeRegexRepository().apply {
            presetFlow("p1").value = listOf(script("ps1"))
            groupFlow("g1").value = listOf(script("gs1"), script("gs2"))
        }
        val vm = RegexViewModel(repo, FakeRegexGroupRepository())
        subscribe(vm)
        vm.load(null, "p1", null)
        assertEquals(listOf("ps1"), vm.uiState.value.scripts.map { it.id })
        vm.load(null, null, "g1")
        assertEquals(listOf("gs1", "gs2"), vm.uiState.value.scripts.map { it.id }, "flatMapLatest 切到组流")
        repo.presetFlow("p1").value = listOf(script("ps1"), script("ps-late")) // 旧流迟发
        assertEquals(listOf("gs1", "gs2"), vm.uiState.value.scripts.map { it.id }, "旧流已被 flatMapLatest 取消，迟发数据不得回流")
    }
}
