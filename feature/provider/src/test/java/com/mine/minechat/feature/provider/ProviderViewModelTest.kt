package com.mine.minechat.feature.provider

import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * [ProviderViewModel] 契约单测（纯 JVM，仓库全 fake）：
 * 拖拽排序内存态（换位即时 / 越界不炸 / 拖拽中屏蔽回流 / 结束一次性写回）+
 * 新建校验（空白名拦截 + trim + 按格式回填默认连接）+ 删除弹窗状态机。
 * 脚手架：Main 落 UnconfinedTestDispatcher（viewModelScope 即时执行）；
 * uiState 是 WhileSubscribed stateIn——断言前用 backgroundScope 订阅打开上游。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProviderViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeProviderRepository : ProviderRepository {
        override val providers = MutableStateFlow<List<Provider>>(emptyList())
        val upserts = mutableListOf<Provider>()
        val deletes = mutableListOf<String>()
        val reorders = mutableListOf<List<String>>()
        override suspend fun getById(id: String): Provider? = null
        override suspend fun upsert(provider: Provider) { upserts += provider }
        override suspend fun delete(id: String) { deletes += id }
        override suspend fun reorder(orderedIds: List<String>) { reorders += orderedIds }
    }

    private fun p(id: String) = Provider(id = id, name = id, type = ProviderType.OpenAI)

    /** 打开 WhileSubscribed 订阅（stateIn 无订阅者时 uiState.value 停在初值）。 */
    private fun kotlinx.coroutines.test.TestScope.subscribe(vararg vms: ProviderViewModel) = vms.forEach { vm ->
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }
    }

    @Test
    fun `拖拽换位即时生效且不落库`() = runTest {
        val repo = FakeProviderRepository().apply { providers.value = listOf(p("a"), p("b"), p("c")) }
        val vm = ProviderViewModel(repo)
        subscribe(vm)
        vm.onMove(0, 2)
        assertEquals(listOf("b", "c", "a"), vm.uiState.value.providers.map { it.id })
        assertTrue(repo.reorders.isEmpty(), "拖拽中不落库（换位只改内存序，视觉与落库竞态隔离）")
    }

    @Test
    fun `越界下标原样不动不抛`() = runTest {
        val repo = FakeProviderRepository().apply { providers.value = listOf(p("a"), p("b"), p("c")) }
        val vm = ProviderViewModel(repo)
        subscribe(vm)
        vm.onMove(-1, 1)
        vm.onMove(5, 0)
        vm.onMove(1, 99)
        assertEquals(listOf("a", "b", "c"), vm.uiState.value.providers.map { it.id })
    }

    @Test
    fun `拖拽期间回流屏蔽结束后回流恢复生效`() = runTest {
        val repo = FakeProviderRepository().apply { providers.value = listOf(p("a"), p("b"), p("c")) }
        val vm = ProviderViewModel(repo)
        subscribe(vm)
        vm.onMove(0, 1) // [b,a,c]，拖拽中
        repo.providers.value = listOf(p("a"), p("b"), p("c")) // 拖拽中回流（防御路径：不覆盖内存序）
        assertEquals(listOf("b", "a", "c"), vm.uiState.value.providers.map { it.id })
        vm.onDragFinished()
        assertEquals(listOf("b", "a", "c"), repo.reorders.single())
        repo.providers.value = listOf(p("x"), p("y")) // 拖拽结束后回流恢复驱动
        assertEquals(listOf("x", "y"), vm.uiState.value.providers.map { it.id })
    }

    @Test
    fun `拖拽结束一次性写回未拖拽或连点不写`() = runTest {
        val repo = FakeProviderRepository().apply { providers.value = listOf(p("a"), p("b"), p("c")) }
        val vm = ProviderViewModel(repo)
        subscribe(vm)
        vm.onDragFinished() // 从未拖拽 → 早退
        assertTrue(repo.reorders.isEmpty())
        vm.onMove(2, 0) // [c,a,b]
        vm.onDragFinished()
        vm.onDragFinished() // 连点 → 不重复写
        assertEquals(1, repo.reorders.size)
        assertEquals(listOf("c", "a", "b"), repo.reorders.single())
    }

    @Test
    fun `点加号先出格式弹层，选完才进名称弹窗`() = runTest {
        val repo = FakeProviderRepository()
        val vm = ProviderViewModel(repo)
        subscribe(vm)

        vm.onAddClick()
        assertTrue(vm.uiState.value.showFormatSheet, "第一步必须是底部格式弹层")
        assertFalse(vm.uiState.value.showCreateDialog, "选格式之前不该出现名称弹窗")

        vm.onFormatPick(ProviderType.OpenAIResponses)
        assertFalse(vm.uiState.value.showFormatSheet)
        assertTrue(vm.uiState.value.showCreateDialog)
        assertEquals(ProviderType.OpenAIResponses, vm.uiState.value.createType)
    }

    @Test
    fun `创建空白名拦截合法名trim并回填格式默认连接`() = runTest {
        val repo = FakeProviderRepository()
        val vm = ProviderViewModel(repo)
        subscribe(vm)
        vm.onAddClick()
        vm.onFormatPick(ProviderType.Google)
        vm.onCreateNameChange("   ")
        vm.onCreateConfirm()
        assertTrue(repo.upserts.isEmpty(), "空白名不落库")
        assertTrue(vm.uiState.value.showCreateDialog, "弹窗保持打开")
        vm.onCreateNameChange("  GPT  ")
        vm.onCreateConfirm()
        val saved = repo.upserts.single()
        assertEquals("GPT", saved.name)
        assertEquals(ProviderType.Google, saved.type)
        assertEquals(ProviderType.Google.defaultBaseUrl, saved.baseUrl, "创建即回填所选格式默认地址（格式创建即定型）")
        assertEquals(ProviderType.Google.defaultPath, saved.path)
        assertTrue(saved.id.isNotBlank(), "新行铸新 id")
        assertFalse(vm.uiState.value.showCreateDialog)
        assertEquals("", vm.uiState.value.createName, "弹窗表单重置")
    }

    @Test
    fun `删除弹窗状态机未知id与空目标不触发落库`() = runTest {
        val repo = FakeProviderRepository().apply { providers.value = listOf(p("a"), p("b")) }
        val vm = ProviderViewModel(repo)
        subscribe(vm)
        vm.onDeleteRequest("nope")
        assertFalse(vm.uiState.value.showDeleteDialog, "未知 id 不开弹窗")
        vm.onDeleteConfirm() // 无暂存目标 → 不删
        assertTrue(repo.deletes.isEmpty())
        vm.onDeleteRequest("a")
        assertTrue(vm.uiState.value.showDeleteDialog)
        assertEquals("a", vm.uiState.value.deleteTargetId)
        assertEquals("a", vm.uiState.value.deleteTargetName)
        vm.onDismissDelete()
        assertFalse(vm.uiState.value.showDeleteDialog, "取消关闭弹窗不删")
        vm.onDeleteRequest("b")
        vm.onDeleteConfirm()
        assertEquals(listOf("b"), repo.deletes)
        assertFalse(vm.uiState.value.showDeleteDialog)
        assertEquals("", vm.uiState.value.deleteTargetId, "确认后弹窗全重置")
    }
}
