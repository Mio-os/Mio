package com.mine.mio.feature.provider

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderCatalogGenerated
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.validateStrictDialectPatchJson
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException

// ProviderViewModel 契约单测（纯 JVM，仓库全 fake）：拖拽排序 + 新建校验 + 删除弹窗。
// uiState 是 WhileSubscribed stateIn——断言前用 backgroundScope 订阅打开上游。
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
        var reorderGate: CompletableDeferred<Unit>? = null
        var reorderError: Throwable? = null
        var deleteError: Throwable? = null
        var upsertError: Throwable? = null
        override suspend fun getById(id: String): Provider? = null
        override suspend fun upsert(provider: Provider) {
            upsertError?.let { throw it }
            upserts += provider
        }
        override suspend fun delete(id: String) {
            deleteError?.let { throw it }
            deletes += id
        }
        override suspend fun reorder(orderedIds: List<String>) {
            reorderGate?.await()
            reorderError?.let { throw it }
            reorders += orderedIds
        }
    }

    private fun p(id: String) = Provider(id = id, name = id, type = ProviderType.OpenAI)

    // 打开 WhileSubscribed 订阅（无订阅者时 uiState.value 停在初值）。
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
    fun `松手写库未完成及旧序回流均不闪回终序到达后恢复`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repo = FakeProviderRepository().apply {
            providers.value = listOf(p("a"), p("b"), p("c"))
            reorderGate = gate
        }
        val vm = ProviderViewModel(repo)
        subscribe(vm)
        vm.onMove(0, 1) // [b, a, c]
        vm.onDragFinished()
        // 写库尚未提交时 Room 吐出旧序/半成品序：不得覆盖内存终序
        repo.providers.value = listOf(p("a").copy(name = "A-mid"), p("b"), p("c"))
        assertEquals(listOf("b", "a", "c"), vm.uiState.value.providers.map { it.id })
        // 写库提交后，若仍有在途旧序迟到：仍屏蔽
        gate.complete(Unit)
        assertEquals(listOf("b", "a", "c"), repo.reorders.single())
        repo.providers.value = listOf(p("a").copy(name = "A-stale"), p("b"), p("c"))
        assertEquals(listOf("b", "a", "c"), vm.uiState.value.providers.map { it.id })
        // 终序回流到场：解除等待并采纳字段更新
        repo.providers.value = listOf(p("b").copy(name = "B-new"), p("a"), p("c"))
        assertEquals(listOf("b", "a", "c"), vm.uiState.value.providers.map { it.id })
        assertEquals("B-new", vm.uiState.value.providers.first().name)
        // 此后外部回流恢复正常驱动
        repo.providers.value = listOf(p("c"), p("b"), p("a"))
        assertEquals(listOf("c", "b", "a"), vm.uiState.value.providers.map { it.id })
    }

    @Test
    fun `点模板即以单源目录默认名称与方言预设保存并打开详情`() = runTest {
        val expectedIds = listOf(
            "dashscope",
            "volcengine",
            "deepseek",
            "openai_chat",
            "openai_responses",
            "google",
            "gemini_interactions",
            "claude",
            "claude_2026_10",
        )
        assertEquals(expectedIds, ProviderTemplate.entries.map { it.id })
        val repo = FakeProviderRepository()
        val vm = ProviderViewModel(repo)
        subscribe(vm)
        ProviderTemplate.entries.zip(ProviderCatalogGenerated.providerTemplates).forEach { (template, spec) ->
            vm.onAddClick()
            assertTrue(vm.uiState.value.showTemplateSheet)
            vm.onTemplatePick(template)
            vm.onTemplatePick(template)
            assertFalse(vm.uiState.value.showTemplateSheet)
            val saved = repo.upserts.last()
            assertEquals(spec.name, saved.name)
            assertEquals(spec.type, saved.type)
            assertEquals(spec.baseUrl, saved.baseUrl)
            assertEquals(spec.path.ifBlank { spec.type.defaultPath }, saved.path)
            val defaultPreset = ProviderCatalogGenerated.protocolMeta(spec.type).defaultPresetId
            if (spec.presetId == defaultPreset) {
                assertEquals("", saved.protocolConfig)
            } else {
                assertEquals("""{"presetId":"${spec.presetId}"}""", saved.protocolConfig)
                assertTrue(validateStrictDialectPatchJson(saved.protocolConfig).isSuccess)
            }
            assertEquals(saved, vm.pendingOpenProvider.value)
            vm.onPendingOpenConsumed()
            assertEquals(null, vm.pendingOpenProvider.value)
        }
        assertEquals(expectedIds.size, repo.upserts.size)
        assertEquals(expectedIds.size, repo.upserts.map { it.id }.distinct().size)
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

    @Test
    fun `反例：onDragFinished远端失败不崩溃自动回滚内存序并弹Error提示`() = runTest {
        val warnings = mutableListOf<String>()
        MineLog.install { level, tag, msg, _ ->
            if (level == MineLog.Level.W) warnings += "$tag: $msg"
        }
        try {
            val repo = FakeProviderRepository().apply {
                providers.value = listOf(p("a"), p("b"), p("c"))
                reorderError = IOException("HTTP 500 reorder failed")
            }
            val vm = ProviderViewModel(repo)
            subscribe(vm)
            val notices = mutableListOf<AppSnackbarNotice>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { notices += it } }

            vm.onMove(0, 2) // [b, c, a]
            assertEquals(listOf("b", "c", "a"), vm.uiState.value.providers.map { it.id })
            vm.onDragFinished()

            assertEquals(listOf("a", "b", "c"), vm.uiState.value.providers.map { it.id }, "落库失败必须回滚回已确认顺序")
            assertEquals(AppSnackbarType.Error, notices.last().type)
            assertTrue(notices.last().message.contains("HTTP 500 reorder failed"))
            assertTrue(warnings.any { it.contains("保存提供商排序失败") })
        } finally {
            MineLog.reset()
        }
    }

    @Test
    fun `反例：删除与按模板创建远端失败收容不崩并弹Error提示`() = runTest {
        val repo = FakeProviderRepository().apply {
            providers.value = listOf(p("a"))
            deleteError = IOException("delete boom")
            upsertError = IOException("create boom")
        }
        val vm = ProviderViewModel(repo)
        subscribe(vm)
        val notices = mutableListOf<AppSnackbarNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { notices += it } }

        vm.onDeleteRequest("a")
        vm.onDeleteConfirm()
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertTrue(notices.last().message.contains("delete boom"))

        vm.onAddClick()
        vm.onTemplatePick(ProviderTemplate.entries.first())
        assertNull(vm.pendingOpenProvider.value, "创建失败不得跳转详情页")
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertTrue(notices.last().message.contains("create boom"))
    }
}
