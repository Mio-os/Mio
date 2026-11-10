package com.mine.minechat.feature.memory

import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// [MemoryFileEditViewModel] 契约单测（纯 JVM，仓库 fake）：加载回填与定位锚 / 域钉死 /
// 别名切分 / 改名重命名 / 保存守卫与结果三态。
@OptIn(ExperimentalCoroutinesApi::class)
class MemoryFileEditViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private data class UpdateCall(
        val scope: MemoryScope,
        val category: MemoryCategory,
        val name: String,
        val newName: String,
        val description: String,
        val aliases: List<String>,
        val body: String,
    )

    private class FakeMemoryRepository : MemoryRepository {
        val getFileCalls = mutableListOf<Triple<MemoryScope, MemoryCategory, String>>()
        var getFileResult: MemoryFile? = null
        val updateCalls = mutableListOf<UpdateCall>()
        var updateResult: MemoryWriteResult = MemoryWriteResult.Success(null)
        var updateGate: CompletableDeferred<Unit>? = null
        override fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>> = TODO()
        override suspend fun getFiles(scope: MemoryScope): List<MemoryFile> = TODO()
        override suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String): MemoryFile? {
            getFileCalls += Triple(scope, category, name)
            return getFileResult?.copy(category = category) // 键含栏：查哪个栏就回哪个栏
        }
        override suspend fun writeFile(scope: MemoryScope, category: MemoryCategory, name: String, content: String, ifVersion: String?): MemoryWriteResult = TODO()
        override suspend fun replaceInFile(scope: MemoryScope, category: MemoryCategory, name: String, oldStr: String, newStr: String, ifVersion: String?): MemoryWriteResult = TODO()
        override suspend fun appendToFile(scope: MemoryScope, category: MemoryCategory, name: String, line: String, ifVersion: String?): MemoryWriteResult = TODO()
        override suspend fun deleteFile(scope: MemoryScope, category: MemoryCategory, name: String, ifVersion: String?): MemoryWriteResult = MemoryWriteResult.Success(null)
        override suspend fun updateFileFields(scope: MemoryScope, category: MemoryCategory, name: String, newName: String, description: String, aliases: List<String>, body: String): MemoryWriteResult {
            updateCalls += UpdateCall(scope, category, name, newName, description, aliases, body)
            updateGate?.await()
            return updateResult
        }
        override suspend fun deleteScopeFiles(scope: MemoryScope): Unit = TODO()
        val setPinnedCalls = mutableListOf<Triple<MemoryScope, MemoryCategory, Pair<String, Boolean>>>()
        override suspend fun setPinned(scope: MemoryScope, category: MemoryCategory, name: String, pinned: Boolean) {
            setPinnedCalls += Triple(scope, category, name to pinned)
        }
        override suspend fun reorder(scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>): Unit = TODO()
        override suspend fun deleteSessionMemory(sessionId: String): Unit = TODO()
        override suspend fun deleteGlobalProgressByMessages(messageIds: List<String>): Unit = TODO()
        override fun runsFlow(scope: MemoryScope): Flow<List<MemoryConsolidationRun>> = TODO()
        override suspend fun clearRuns(scope: MemoryScope): Unit = TODO()
    }

    private fun file(name: String, category: MemoryCategory = MemoryCategory.PROFILE, content: String = "c") =
        MemoryFile(category = category, name = name, content = content, description = "描述", aliases = emptyList(), body = "正文", updatedAt = 0L)

    // 构好即 load（Unconfined Main 即时执行，返回时状态已就绪）
    private fun loadedVm(
        repo: FakeMemoryRepository,
        category: String = "comprehensive",
        scope: String = "global",
        assistantId: String = "",
        name: String = "k",
    ): MemoryFileEditViewModel = MemoryFileEditViewModel(repo).apply { load(name, category, scope, assistantId) }

    @Test
    fun `load未命中置错提示再load不重查`() = runTest {
        val repo = FakeMemoryRepository() // getFileResult = null
        val vm = MemoryFileEditViewModel(repo)
        vm.load("ghost", "comprehensive", "global", "")
        val s = vm.uiState.value
        assertTrue(s.loaded)
        assertEquals("记忆文件不存在（可能已被删除）", s.error)
        assertEquals("ghost", s.key, "失败态仍记锚：名字可改可保存（新建语义）")
        assertEquals("ghost", s.name)
        vm.load("ghost2", "profile", "global", "")
        assertEquals(1, repo.getFileCalls.size, "已 loaded：再 load 早退不重查（防重建覆盖未保存草稿）")
    }

    @Test
    fun `load成功回填字段字节数与定位锚`() = runTest {
        val content = "---\nname: 旅行\n---\n正文"
        val repo = FakeMemoryRepository().apply {
            getFileResult = MemoryFile(
                category = MemoryCategory.COMPREHENSIVE,
                name = "旅行",
                content = content,
                description = "用户偏好",
                aliases = listOf("出游", "行程"),
                body = "正文",
                updatedAt = 5L,
            )
        }
        val vm = loadedVm(repo, name = "旅行")
        val s = vm.uiState.value
        assertTrue(s.loaded)
        assertNull(s.error)
        assertEquals("旅行", s.key, "key = 加载时文件名（定位锚）")
        assertEquals("旅行", s.name)
        assertEquals("用户偏好", s.description)
        assertEquals("出游, 行程", s.aliases, "aliases joinToString 逗号空格")
        assertEquals("正文", s.body)
        assertEquals(content.toByteArray().size, s.bytes, "bytes = content 字节数")
        assertFalse(s.saved)
    }

    @Test
    fun `栏参数大小写不敏感域参数钉死归属`() = runTest {
        val repo = FakeMemoryRepository().apply { getFileResult = file("k") }
        assertEquals(MemoryCategory.PROFILE, loadedVm(repo, category = "PROFILE").uiState.value.category)
        assertEquals(MemoryCategory.PROFILE, loadedVm(repo, category = "profile").uiState.value.category)
        assertEquals(MemoryCategory.COMPREHENSIVE, loadedVm(repo, category = "杂项").uiState.value.category, "非 profile 一律综合栏")
        // scope=assistant → 保存走 assistant(id)；global → global()（assistantId 被忽略）
        val vmA = loadedVm(repo, category = "profile", scope = "assistant", assistantId = "a9")
        vmA.save()
        assertEquals(MemoryScope.assistant("a9"), repo.updateCalls.last().scope, "assistant 域保存钉助手 id")
        val vmG = loadedVm(repo, category = "profile", scope = "global", assistantId = "ignored")
        vmG.save()
        assertEquals(MemoryScope.global(), repo.updateCalls.last().scope, "global 域忽略 assistantId")
    }

    @Test
    fun `别名中英逗号混合切分清洗`() = runTest {
        val repo = FakeMemoryRepository().apply { getFileResult = file("k") }
        val vm = loadedVm(repo)
        vm.onAliasesChange("a, b，c,,")
        vm.save()
        assertEquals(listOf("a", "b", "c"), repo.updateCalls.single().aliases, "两式逗号切分 + trim + 去空")
    }

    @Test
    fun `改名保存旧锚定位新锚迁移字节数刷新`() = runTest {
        val repo = FakeMemoryRepository().apply { getFileResult = file("旧名") }
        val vm = loadedVm(repo, category = "profile")
        vm.onNameChange("新名")
        repo.updateResult = MemoryWriteResult.Success(file("新名", content = "新内容"))
        vm.save()
        val call = repo.updateCalls.single()
        assertEquals("旧名", call.name, "name = 加载时锚（改名不漂移定位）")
        assertEquals("新名", call.newName)
        val s = vm.uiState.value
        assertEquals("新名", s.key, "保存成功锚迁移，后续保存仍指向新名")
        assertTrue(s.saved)
        assertFalse(s.saving)
        assertEquals("新内容".toByteArray().size, s.bytes, "bytes 随保存结果刷新")
        assertNull(s.error)
    }

    @Test
    fun `保存守卫与结果三态映射`() = runTest {
        // ① 未 loaded：不进仓库
        val freshRepo = FakeMemoryRepository()
        MemoryFileEditViewModel(freshRepo).save()
        assertTrue(freshRepo.updateCalls.isEmpty(), "未 loaded 直接 return")
        // ② saving 在飞：防重入
        val repo = FakeMemoryRepository().apply { getFileResult = file("k") }
        val gate = CompletableDeferred<Unit>()
        repo.updateGate = gate
        val vm = loadedVm(repo)
        vm.save()
        assertTrue(vm.uiState.value.saving)
        vm.save()
        assertEquals(1, repo.updateCalls.size, "saving=true 在飞期间不重入")
        gate.complete(Unit)
        runCurrent()
        assertFalse(vm.uiState.value.saving)
        // ③ Conflict / Rejected 文案
        repo.updateResult = MemoryWriteResult.Conflict(null)
        vm.save()
        assertEquals("版本冲突，请重进本页再改", vm.uiState.value.error)
        assertFalse(vm.uiState.value.saving)
        repo.updateResult = MemoryWriteResult.Rejected("目标名已存在")
        vm.save()
        assertEquals("目标名已存在", vm.uiState.value.error)
        // ④ 成功后字段编辑使 saved 失效
        repo.updateResult = MemoryWriteResult.Success(null)
        vm.save()
        assertTrue(vm.uiState.value.saved)
        vm.onBodyChange("改")
        assertFalse(vm.uiState.value.saved, "任何字段编辑翻回未保存")
    }

    // ---- 常驻开关（2026-11-10 自列表行尾移入编辑页：开关即写库，不随保存走）----

    @Test
    fun `常驻开关即写库走定位锚钉路由域`() = runTest {
        val repo = FakeMemoryRepository().apply { getFileResult = file("k") }
        val vm = loadedVm(repo, scope = "assistant", assistantId = "a7")
        vm.onNameChange("改名未保存")
        vm.onPinnedChange(true)
        val call = repo.setPinnedCalls.single()
        assertEquals(MemoryScope.assistant("a7"), call.first, "开关钉路由域")
        assertEquals("k", call.third.first, "名走定位锚：改名未保存仍拨库里的原名")
        assertTrue(call.third.second, "开常驻只拨 pinned")
        assertTrue(vm.uiState.value.pinned)
        assertFalse(vm.uiState.value.saved, "开关不进 saved 语义（内容未动不算已保存）")
    }

    @Test
    fun `未loaded常驻开关被拦`() = runTest {
        val repo = FakeMemoryRepository()
        MemoryFileEditViewModel(repo).onPinnedChange(true)
        assertTrue(repo.setPinnedCalls.isEmpty(), "未 loaded 直接 return")
    }

    @Test
    fun `load与seed回填pinned`() = runTest {
        val repo = FakeMemoryRepository().apply { getFileResult = file("k").copy(pinned = true) }
        assertTrue(loadedVm(repo).uiState.value.pinned, "load 回填 pinned")
        val vm2 = MemoryFileEditViewModel(FakeMemoryRepository())
        vm2.seed(file("快照").copy(pinned = true))
        assertTrue(vm2.uiState.value.pinned, "seed 种入快照 pinned")
    }

    // ---- 首帧兜底快照（seed：列表页快照随路由送入，对齐工具页 2026-11-06 手法）----

    @Test
    fun `seed种入快照但loaded保持false且保存被拦`() = runTest {
        val repo = FakeMemoryRepository()
        val vm = MemoryFileEditViewModel(repo)
        vm.seed(
            MemoryFile(
                category = MemoryCategory.PROFILE,
                name = "饮食",
                content = "---\nname: 饮食\n---\n正文",
                description = "偏好",
                aliases = listOf("口味", "忌口"),
                body = "正文",
                updatedAt = 1L,
            ),
        )
        val s = vm.uiState.value
        assertFalse(s.loaded, "seed 只作首帧渲染不做权威：装载前保存仍被 !loaded 拦死")
        assertEquals("饮食", s.name)
        assertEquals("偏好", s.description)
        assertEquals("口味, 忌口", s.aliases)
        assertEquals("正文", s.body)
        assertTrue(s.bytes > 0, "字节数按快照 content 计")
        vm.save()
        assertTrue(repo.updateCalls.isEmpty(), "未 loaded：seed 态不进仓库")
    }

    @Test
    fun `seed幂等且load到场以库真值接管`() = runTest {
        val repo = FakeMemoryRepository().apply { getFileResult = file("库真值") }
        val vm = MemoryFileEditViewModel(repo)
        vm.seed(file("快照"))
        vm.seed(file("第二次快照"))
        assertEquals("快照", vm.uiState.value.name, "seed 幂等：只种第一次")
        vm.load("库真值", "comprehensive", "global", "")
        val s = vm.uiState.value
        assertTrue(s.loaded)
        assertEquals("库真值", s.name, "load 到场以库真值接管 seed 态")
        assertEquals("库真值", s.key)
    }
}
