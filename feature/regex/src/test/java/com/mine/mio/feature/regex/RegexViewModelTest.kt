package com.mine.mio.feature.regex

import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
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

// RegexViewModel 契约单测：三入口互斥归属与数据源切换、新建默认名/作用域、导入归属覆写、启停取反
// uiState 是 WhileSubscribed stateIn——断言前用 backgroundScope 订阅打开上游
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
        private val groupFlows = mutableMapOf<String, MutableStateFlow<List<RegexScript>>>()
        private val ownerFlows = mutableMapOf<String, MutableStateFlow<List<RegexScript>>>()
        val upserts = mutableListOf<RegexScript>()
        fun groupFlow(id: String) = groupFlows.getOrPut(id) { MutableStateFlow(emptyList<RegexScript>()) }
        fun ownerFlow(id: String) = ownerFlows.getOrPut(id) { MutableStateFlow(emptyList<RegexScript>()) }
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = ownerFlow(assistantId)
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = groupFlow(groupId)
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

    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: RegexViewModel) =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }

    @Test
    fun `组入口层级组名回填缺失回空`() = runTest {
        val groupRepo = FakeRegexGroupRepository().apply { stored["g1"] = RegexGroup(id = "g1", name = "我的组") }
        val vm = RegexViewModel(FakeRegexRepository(), groupRepo)
        subscribe(vm)
        vm.load(null, "g1")
        assertEquals(RegexLevel.GROUP, vm.uiState.value.level)
        assertEquals("我的组", vm.uiState.value.groupName)
        vm.load(null, "ghost")
        assertEquals(RegexLevel.GROUP, vm.uiState.value.level)
        assertEquals("", vm.uiState.value.groupName)
    }

    @Test
    fun `新建空白名回落默认名归属随入口`() = runTest {
        val repo = FakeRegexRepository()
        val groupVm = RegexViewModel(repo, FakeRegexGroupRepository())
        groupVm.load(null, "g9")
        var groupCreatedId = ""
        groupVm.onCreate("  ") { script -> groupCreatedId = script.id }
        val inGroup = repo.upserts.single()
        assertEquals("新建脚本", inGroup.name)
        assertEquals(RegexScope.GLOBAL, inGroup.scope)
        assertEquals("g9", inGroup.groupId)
        assertNull(inGroup.ownerAssistantId)
        assertTrue(groupCreatedId.isNotBlank())

        repo.upserts.clear()
        val assistantVm = RegexViewModel(repo, FakeRegexGroupRepository())
        assistantVm.load("a1", null)
        assistantVm.onCreate("  ") {}
        val inAssistant = repo.upserts.single()
        assertEquals(RegexScope.SCOPED, inAssistant.scope)
        assertEquals("a1", inAssistant.ownerAssistantId)
        assertNull(inAssistant.groupId)

        repo.upserts.clear()
        val globalVm = RegexViewModel(repo, FakeRegexGroupRepository())
        globalVm.onCreate("  ") {}
        val inGlobal = repo.upserts.single()
        assertNull(inGlobal.ownerAssistantId)
        assertNull(inGlobal.groupId)
        assertEquals(RegexScope.GLOBAL, inGlobal.scope)
    }

    @Test
    fun `导入ST正则逐条落库归属随当前入口`() = runTest {
        val repo = FakeRegexRepository()
        val vm = RegexViewModel(repo, FakeRegexGroupRepository())
        vm.load("a1", null)
        val root = Json.parseToJsonElement(
            """
            {"regex_scripts": [
                {"scriptName": "脚本一", "findRegex": "a+"},
                {"scriptName": "脚本二", "findRegex": "b+", "placement": [2, 6]}
            ]}
            """.trimIndent()
        )
        vm.onImport(root, "回退名")
        assertEquals(2, repo.upserts.size)
        repo.upserts.forEach { s ->
            assertEquals("a1", s.ownerAssistantId)
            assertNull(s.groupId)
            assertEquals(RegexScope.SCOPED, s.scope)
        }
        assertEquals(listOf("脚本一", "脚本二"), repo.upserts.map { it.name })
    }

    @Test
    fun `启停取反回写未知id不落库`() = runTest {
        val repo = FakeRegexRepository().apply {
            groupFlow("g1").value = listOf(script("s1"), script("s2", disabled = true))
        }
        val vm = RegexViewModel(repo, FakeRegexGroupRepository())
        subscribe(vm)
        vm.load(null, "g1")
        vm.onToggleDisabled("s1")
        val saved = repo.upserts.single()
        assertEquals("s1", saved.id)
        assertTrue(saved.disabled)
        vm.onToggleDisabled("s2")
        assertFalse(repo.upserts[1].disabled)
        vm.onToggleDisabled("ghost")
        assertEquals(2, repo.upserts.size)
    }

    @Test
    fun `入口切换换数据源旧流不再回流`() = runTest {
        val repo = FakeRegexRepository().apply {
            ownerFlow("a1").value = listOf(script("as1"))
            groupFlow("g1").value = listOf(script("gs1"), script("gs2"))
        }
        val vm = RegexViewModel(repo, FakeRegexGroupRepository())
        subscribe(vm)
        vm.load("a1", null)
        assertEquals(listOf("as1"), vm.uiState.value.scripts.map { it.id })
        vm.load(null, "g1")
        assertEquals(listOf("gs1", "gs2"), vm.uiState.value.scripts.map { it.id })
        repo.ownerFlow("a1").value = listOf(script("as1"), script("as-late"))
        assertEquals(listOf("gs1", "gs2"), vm.uiState.value.scripts.map { it.id })
    }
}
