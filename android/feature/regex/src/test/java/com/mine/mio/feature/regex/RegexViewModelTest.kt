package com.mine.mio.feature.regex

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import java.io.IOException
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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// RegexViewModel 契约与防崩溃单测：三入口互斥归属、新建未落库草稿零预写、导入校验与异常收容、启停/删除错误回显。
// uiState 是 WhileSubscribed stateIn——断言前用 backgroundScope 订阅打开上游。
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
        val deletedIds = mutableListOf<String>()
        var upsertError: Throwable? = null
        var deleteError: Throwable? = null
        var rejectEmptyFindRegex: Boolean = false
        fun groupFlow(id: String) = groupFlows.getOrPut(id) { MutableStateFlow(emptyList<RegexScript>()) }
        fun ownerFlow(id: String) = ownerFlows.getOrPut(id) { MutableStateFlow(emptyList<RegexScript>()) }
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = ownerFlow(assistantId)
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = groupFlow(groupId)
        override suspend fun getById(id: String): RegexScript? = TODO()
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = TODO()
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = TODO()
        override suspend fun upsert(script: RegexScript) {
            upsertError?.let { throw it }
            if (rejectEmptyFindRegex && script.findRegex.isBlank()) {
                throw IOException("查找正则不能为空")
            }
            upserts += script
        }
        override suspend fun delete(id: String) {
            deleteError?.let { throw it }
            deletedIds += id
        }
    }

    private class FakeRegexGroupRepository : RegexGroupRepository {
        override val groupsWithCount = MutableStateFlow<List<RegexGroup>>(emptyList())
        val stored = mutableMapOf<String, RegexGroup>()
        var getByIdError: Throwable? = null
        override suspend fun getById(id: String): RegexGroup? {
            getByIdError?.let { throw it }
            return stored[id]
        }
        override suspend fun create(name: String): String = TODO()
        override suspend fun rename(id: String, name: String) { TODO() }
        override suspend fun delete(id: String) { TODO() }
    }

    private fun script(id: String, disabled: Boolean = false) =
        RegexScript(id = id, name = id, findRegex = "f-$id", disabled = disabled)

    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: RegexViewModel): MutableList<AppSnackbarNotice> {
        val notices = mutableListOf<AppSnackbarNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { notices += it } }
        return notices
    }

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
    fun `新建仅生成未落库草稿不触发空正则upsert且保留入口归属`() = runTest {
        val repo = FakeRegexRepository().apply { rejectEmptyFindRegex = true }
        val groupVm = RegexViewModel(repo, FakeRegexGroupRepository())
        groupVm.load(null, "g9")
        var groupDraft: RegexScript? = null
        groupVm.onCreate("  ") { script -> groupDraft = script }
        assertTrue(repo.upserts.isEmpty(), "新建脚本不得向服务端预写空 findRegex（防止 HTTP 400 崩溃）")
        assertEquals("", groupDraft!!.id, "未落库草稿 id 为空串，交由详情页新建态保存")
        assertEquals("新建脚本", groupDraft!!.name)
        assertEquals(RegexScope.GLOBAL, groupDraft!!.scope)
        assertEquals("g9", groupDraft!!.groupId)
        assertNull(groupDraft!!.ownerAssistantId)

        val assistantVm = RegexViewModel(repo, FakeRegexGroupRepository())
        assistantVm.load("a1", null)
        var assistantDraft: RegexScript? = null
        assistantVm.onCreate("  去思维链  ") { assistantDraft = it }
        assertTrue(repo.upserts.isEmpty())
        assertEquals("", assistantDraft!!.id)
        assertEquals("去思维链", assistantDraft!!.name)
        assertEquals(RegexScope.SCOPED, assistantDraft!!.scope)
        assertEquals("a1", assistantDraft!!.ownerAssistantId)
        assertNull(assistantDraft!!.groupId)

        val globalVm = RegexViewModel(repo, FakeRegexGroupRepository())
        var globalDraft: RegexScript? = null
        globalVm.onCreate("  ") { globalDraft = it }
        assertTrue(repo.upserts.isEmpty())
        assertEquals("", globalDraft!!.id)
        assertNull(globalDraft!!.ownerAssistantId)
        assertNull(globalDraft!!.groupId)
        assertEquals(RegexScope.GLOBAL, globalDraft!!.scope)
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
            """.trimIndent(),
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
    fun `导入非法正则或坏JSON不崩并提示错误`() = runTest {
        val repo = FakeRegexRepository()
        val vm = RegexViewModel(repo, FakeRegexGroupRepository())
        val notices = subscribe(vm)
        vm.load(null, "g1")

        val badRegexRoot = Json.parseToJsonElement(
            """
            {"regex_scripts": [
                {"scriptName": "坏脚本", "findRegex": "[unclosed"},
                {"scriptName": "好脚本", "findRegex": "ok+"}
            ]}
            """.trimIndent(),
        )
        vm.onImport(badRegexRoot, "导入")
        assertEquals(listOf("好脚本"), repo.upserts.map { it.name }, "非法正则被拦下不落库，合法脚本正常导入")
        assertNotNull(vm.uiState.value.errorMessage)
        assertEquals(AppSnackbarType.Error, notices.last().type)

        vm.onImport(Json.parseToJsonElement("[]"), "坏根")
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertNotNull(vm.uiState.value.errorMessage)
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
    fun `启停删除与组加载遇服务端异常受控回显不崩溃`() = runTest {
        val repo = FakeRegexRepository().apply {
            groupFlow("g1").value = listOf(script("s1"))
            upsertError = IOException("正则表达式语法错误：服务器拒收")
            deleteError = IllegalStateException("删除失败：后端异常")
        }
        val groupRepo = FakeRegexGroupRepository().apply {
            getByIdError = IOException("连接超时")
        }
        val vm = RegexViewModel(repo, groupRepo)
        val notices = subscribe(vm)

        vm.load(null, "g1")
        assertEquals("连接超时", vm.uiState.value.errorMessage)
        assertEquals("连接超时", notices.last().message)

        vm.onToggleDisabled("s1")
        assertEquals("正则表达式语法错误：服务器拒收", vm.uiState.value.errorMessage)
        assertEquals(AppSnackbarType.Error, notices.last().type)

        vm.onDelete("s1")
        assertEquals("删除失败：后端异常", vm.uiState.value.errorMessage)
        assertEquals("删除失败：后端异常", notices.last().message)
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
