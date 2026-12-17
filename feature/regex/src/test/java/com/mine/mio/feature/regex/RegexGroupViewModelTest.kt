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
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// RegexGroupViewModel 契约单测：新建/导入建组/导出文件名/重命名回落；writePendingExport 涉 SAF 不在纯 JVM 范围
@OptIn(ExperimentalCoroutinesApi::class)
class RegexGroupViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeRegexGroupRepository : RegexGroupRepository {
        override val groupsWithCount = MutableStateFlow<List<RegexGroup>>(emptyList())
        val stored = mutableMapOf<String, RegexGroup>()
        val creates = mutableListOf<String>()
        val createdIds = mutableListOf<String>()
        val renames = mutableListOf<Pair<String, String>>()
        var error: Throwable? = null
        override suspend fun getById(id: String): RegexGroup? {
            error?.let { throw it }
            return stored[id]
        }
        override suspend fun create(name: String): String {
            error?.let { throw it }
            creates += name
            val id = "ng-${creates.size}"
            createdIds += id
            return id
        }
        override suspend fun rename(id: String, name: String) {
            error?.let { throw it }
            renames += id to name
        }
        override suspend fun delete(id: String) {
            error?.let { throw it }
        }
    }

    private class FakeRegexRepository : RegexRepository {
        override val globalScripts = MutableStateFlow<List<RegexScript>>(emptyList())
        private val groupFlows = mutableMapOf<String, MutableStateFlow<List<RegexScript>>>()
        val upserts = mutableListOf<RegexScript>()
        fun groupFlow(id: String) = groupFlows.getOrPut(id) { MutableStateFlow(emptyList<RegexScript>()) }
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = MutableStateFlow(emptyList<RegexScript>())
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = groupFlow(groupId)
        override suspend fun getById(id: String): RegexScript? = TODO()
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = TODO()
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = TODO()
        override suspend fun upsert(script: RegexScript) { upserts += script }
        override suspend fun delete(id: String) { TODO() }
    }

    private fun script(id: String) = RegexScript(id = id, name = "脚本$id", findRegex = "f-$id")

    @Test
    fun `新建空白名回落默认并回传新组id`() = runTest {
        val groupRepo = FakeRegexGroupRepository()
        val vm = RegexGroupViewModel(groupRepo, FakeRegexRepository())
        var createdId = ""
        vm.onCreate("  ") { createdId = it }
        assertEquals(listOf("新正则组"), groupRepo.creates, "空白名回落默认组名")
        assertEquals(groupRepo.createdIds.single(), createdId, "onCreated 回传仓库铸的新 id 供进组详情")
        vm.onCreate("  我的组  ") {}
        assertEquals("我的组", groupRepo.creates[1], "合法名 trim 落库")
    }

    @Test
    fun `全部文件解析失败不建空组只报结果`() = runTest {
        val groupRepo = FakeRegexGroupRepository()
        val vm = RegexGroupViewModel(groupRepo, FakeRegexRepository())
        var imported = -1
        var failed = -1
        vm.onImport(roots = emptyList(), name = "任意名", failedFiles = 2) { i, f -> imported = i; failed = f }
        assertTrue(groupRepo.creates.isEmpty(), "roots 空不建空组")
        assertEquals(0, imported)
        assertEquals(2, failed, "失败文件数由 Host 统计随结果回传")
    }

    @Test
    fun `多选导入建一组收全部脚本`() = runTest {
        val groupRepo = FakeRegexGroupRepository()
        val regexRepo = FakeRegexRepository()
        val vm = RegexGroupViewModel(groupRepo, regexRepo)
        val twoScripts = Json.parseToJsonElement(
            """{"regex_scripts": [{"scriptName": "甲", "findRegex": "a"}, {"scriptName": "乙", "findRegex": "b"}]}"""
        )
        val singleScript = Json.parseToJsonElement("""{"scriptName": "丙", "findRegex": "c"}""")
        var imported = -1
        var failed = -1
        vm.onImport(listOf(twoScripts, singleScript), name = "  ", failedFiles = 0) { i, f -> imported = i; failed = f }
        assertEquals(1, groupRepo.creates.size, "多选导入只建一个组收全部")
        assertEquals("新正则组", groupRepo.creates.single(), "空白组名回落默认名")
        assertEquals(3, regexRepo.upserts.size, "两文件 2+1 条脚本全落库")
        val newGroupId = groupRepo.createdIds.single()
        regexRepo.upserts.forEach { s ->
            assertEquals(newGroupId, s.groupId, "导入脚本全部挂到新组")
            assertEquals(RegexScope.GLOBAL, s.scope, "组内脚本固定 GLOBAL 作用域")
        }
        assertEquals(3, imported)
        assertEquals(0, failed)
    }

    @Test
    fun `非脚本 JSON 计为失败且不建空组`() = runTest {
        val groupRepo = FakeRegexGroupRepository()
        val vm = RegexGroupViewModel(groupRepo, FakeRegexRepository())
        val roots = listOf(Json.parseToJsonElement("{}"), Json.parseToJsonElement("[]"))
        var result: Pair<Int, Int>? = null
        vm.onImport(roots, name = "导入", failedFiles = 1) { imported, failed -> result = imported to failed }
        assertEquals(0 to 3, result)
        assertTrue(groupRepo.creates.isEmpty())
    }

    @Test
    fun `导出回传组名文件名组不存在无回调`() = runTest {
        val groupRepo = FakeRegexGroupRepository().apply { stored["g1"] = RegexGroup(id = "g1", name = "G") }
        val regexRepo = FakeRegexRepository().apply { groupFlow("g1").value = listOf(script("s1")) }
        val vm = RegexGroupViewModel(groupRepo, regexRepo)
        var ready: String? = null
        vm.onExport("g1") { ready = it }
        assertEquals("G.json", ready, "整组导出一文件，文件名 = 组名.json（StRegexWriter 真序列化）")
        vm.onExport("ghost") { ready = "不应回调" }
        assertEquals("G.json", ready, "组不存在静默返回不回调")
    }

    @Test
    fun `重命名空白回落默认名`() = runTest {
        val groupRepo = FakeRegexGroupRepository()
        val vm = RegexGroupViewModel(groupRepo, FakeRegexRepository())
        vm.onRename("g1", "  ")
        assertEquals(listOf("g1" to "新正则组"), groupRepo.renames, "空白名回落与新建同默认名")
        vm.onRename("g1", " 组B ")
        assertEquals("g1" to "组B", groupRepo.renames[1], "合法名 trim 后透传仓库")
    }

    @Test
    fun `组操作遇服务端异常受控弹错不崩溃`() = runTest {
        val groupRepo = FakeRegexGroupRepository().apply { error = IOException("服务不可用") }
        val vm = RegexGroupViewModel(groupRepo, FakeRegexRepository())
        val notices = mutableListOf<AppSnackbarNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { notices += it } }

        var createdCalled = false
        vm.onCreate("组1") { createdCalled = true }
        vm.onRename("g1", "新名")
        vm.onDelete("g1")
        var exportCalled = false
        vm.onExport("g1") { exportCalled = true }

        assertTrue(!createdCalled && !exportCalled, "异常时不触发成功回调")
        assertEquals(4, notices.size)
        assertTrue(notices.all { it.type == AppSnackbarType.Error && it.message == "服务不可用" })
    }
}
