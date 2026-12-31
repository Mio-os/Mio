package com.mine.mio.feature.preset

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.TavernPreset
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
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

// PresetDetailViewModel 契约单测：草稿驻内存 / 挂载卸载删除排序 / systemPrompt 守卫 / saveIfDirty
@OptIn(ExperimentalCoroutinesApi::class)
class PresetDetailViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // 预设仓库 fake：只实现被调的 getById / upsert
    private class FakePresetRepository : PresetRepository {
        private val byId = mutableMapOf<String, TavernPreset>()
        val upserts = mutableListOf<TavernPreset>()
        var upsertError: Throwable? = null
        var upsertGate: CompletableDeferred<Unit>? = null
        override val presets: Flow<List<TavernPreset>> get() = TODO()
        override suspend fun getById(id: String): TavernPreset? = byId[id]
        override suspend fun upsert(preset: TavernPreset) {
            upsertGate?.await()
            upsertError?.let { throw it }
            upserts += preset
            byId[preset.id] = preset
        }
        override suspend fun delete(id: String) {
            TODO()
        }

        fun seed(preset: TavernPreset) {
            byId[preset.id] = preset
        }

        fun remove(id: String) {
            byId.remove(id)
        }
    }

    private fun e(
        index: Int,
        identifier: String,
        mounted: Boolean = true,
        enabled: Boolean = true,
        systemPrompt: Boolean = false,
    ) = PresetEntry(
        entryIndex = index,
        identifier = identifier,
        name = identifier,
        enabled = enabled,
        systemPrompt = systemPrompt,
        mounted = mounted,
    )

    private fun preset(id: String, name: String, entries: List<PresetEntry>) =
        TavernPreset(id = id, name = name, entries = entries)

    @Test
    fun `preset persists squash switch in both directions`() = runTest {
        val repo = FakePresetRepository().apply { seed(TavernPreset("p1", "预设")) }
        val vm = PresetDetailViewModel(repo)
        vm.load("p1")
        vm.onSquashChange(true)
        vm.saveIfDirty()
        assertEquals(true, repo.getById("p1")?.squashSystemMessages)

        vm.onSquashChange(false)
        vm.saveIfDirty()
        assertEquals(false, repo.getById("p1")?.squashSystemMessages)
    }

    @Test
    fun `load同id重进不清空换id先重置再填充`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(preset("p1", "甲", listOf(e(0, "a"), e(1, "b"))))
            seed(preset("p2", "乙", listOf(e(0, "c"))))
        }
        val vm = PresetDetailViewModel(repo)
        vm.load("p1")
        assertEquals("甲", vm.uiState.value.name)
        vm.onNameChange("草稿") // 制造脏草稿
        repo.remove("p1") // 极端场景：同 id 重进且取数落空
        vm.load("p1")
        val kept = vm.uiState.value
        assertEquals("草稿", kept.name, "同 id 重进不先清空：取数落空也保留旧草稿（防列表瞬空夹滚动回顶）")
        assertEquals(listOf("a", "b"), kept.entries.map { it.identifier })
        assertTrue(kept.loaded)
        assertTrue(kept.dirty)
        vm.load("ghost") // 换 id → 先重置；取数落空 → 停在重置后的空态
        val reset = vm.uiState.value
        assertEquals("", reset.name, "换 id 先重置：旧草稿字段不残留")
        assertTrue(reset.entries.isEmpty())
        assertFalse(reset.loaded, "重置后未填充前 loaded=false")
        vm.load("p2") // 换到真实预设 → 重置后填充
        val filled = vm.uiState.value
        assertEquals("乙", filled.name)
        assertEquals("p2", filled.presetId)
        assertEquals(listOf("c"), filled.entries.map { it.identifier })
        assertFalse(filled.dirty, "load 填充后脏位归零")
    }

    @Test
    fun `挂载条目移到挂载区头部并停用归一下标`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(
                preset(
                    "p1", "甲",
                    listOf(e(0, "m0"), e(1, "m1"), e(2, "target", mounted = false), e(3, "u0", mounted = false)),
                ),
            )
        }
        val vm = PresetDetailViewModel(repo)
        vm.load("p1")
        vm.onMountEntry("target")
        val state = vm.uiState.value
        val entries = state.entries
        assertEquals("target", entries[0].identifier, "挂载条目移到 entries[0]（归一后挂载区头部）")
        assertEquals(listOf("target", "m0", "m1", "u0"), entries.map { it.identifier }, "原挂载区整体后移一位，未挂载区仍殿后")
        assertTrue(entries[0].mounted, "挂载 = mounted=true")
        assertFalse(entries[0].enabled, "挂载即停用")
        assertEquals(List(entries.size) { it }, entries.map { it.entryIndex }, "entryIndex 归一 0..n-1")
        assertTrue(state.dirty, "内存改动即置脏")
    }

    @Test
    fun `系统提示词条目卸载删除零变化普通条目生效`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(
                preset(
                    "p1", "甲",
                    listOf(e(0, "sys", systemPrompt = true), e(1, "norm"), e(2, "m2"), e(3, "u0", mounted = false)),
                ),
            )
        }
        val vm = PresetDetailViewModel(repo)
        vm.load("p1")
        val before = vm.uiState.value
        vm.onUnmountEntry("sys")
        vm.onDeleteEntry("sys")
        assertEquals(before, vm.uiState.value, "systemPrompt 条目守卫原样返回：卸载/删除皆零变化（含 dirty）")
        vm.onUnmountEntry("norm")
        val afterUnmount = vm.uiState.value
        assertEquals(listOf("sys", "m2", "norm", "u0"), afterUnmount.entries.map { it.identifier }, "卸载条目离开挂载区，落未挂载区（按源码落紧随挂载区的首位）")
        assertFalse(afterUnmount.entries[2].mounted)
        assertFalse(afterUnmount.entries[2].enabled, "卸载即停用")
        assertTrue(afterUnmount.dirty)
        vm.onDeleteEntry("m2")
        val afterDelete = vm.uiState.value
        assertEquals(listOf("sys", "norm", "u0"), afterDelete.entries.map { it.identifier }, "普通条目直接移除")
        assertEquals(List(3) { it }, afterDelete.entries.map { it.entryIndex }, "删除后下标重新归一")
    }

    @Test
    fun `拖拽仅挂载区内重排越界或相等完全不变`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(
                preset(
                    "p1", "甲",
                    listOf(e(0, "m0"), e(1, "m1"), e(2, "m2"), e(3, "m3"), e(4, "u0", mounted = false), e(5, "u1", mounted = false)),
                ),
            )
        }
        val vm = PresetDetailViewModel(repo)
        vm.load("p1")
        val before = vm.uiState.value
        vm.onMoveEntry(-1, 0)
        vm.onMoveEntry(0, 99)
        vm.onMoveEntry(3, 4) // 4 越出挂载区下标界（挂载区 0..3）
        vm.onMoveEntry(2, 2)
        assertEquals(before, vm.uiState.value, "越界或 from==to 整态原样返回（含 dirty）")
        vm.onMoveEntry(0, 2) // 挂载区相对下标
        val after = vm.uiState.value.entries
        assertEquals(listOf("m1", "m2", "m0", "m3", "u0", "u1"), after.map { it.identifier }, "仅挂载区内重排，未挂载区不动")
        assertEquals(List(6) { it }, after.map { it.entryIndex }, "重排后下标归一 0..5")
        assertTrue(vm.uiState.value.dirty)
    }

    @Test
    fun `新建条目落挂载区尾部签裸UUID默认停用`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(preset("p1", "甲", listOf(e(0, "m0"), e(1, "m1"), e(2, "u0", mounted = false))))
        }
        val vm = PresetDetailViewModel(repo)
        vm.load("p1")
        vm.onCreateEntry()
        val entries = vm.uiState.value.entries
        assertEquals(4, entries.size)
        val created = entries[2]
        assertEquals("新建条目", created.name)
        assertTrue(created.mounted, "新建即挂载，位于挂载区尾部（未挂载区仍殿后）")
        assertFalse(created.enabled, "新建默认停用")
        assertTrue(UUID_PATTERN.toRegex().matches(created.identifier), "identifier = 本机签发的裸 UUID（对齐 ST handleNewPrompt）")
        assertEquals(listOf("m0", "m1", created.identifier, "u0"), entries.map { it.identifier })
        assertEquals(List(4) { it }, entries.map { it.entryIndex }, "新建后下标归一 0..3")
        assertTrue(vm.uiState.value.dirty)
    }

    @Test
    fun `saveIfDirty未加载或未脏零落库脏则整组trim落库`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(preset("p1", "甲", listOf(e(0, "a", enabled = false), e(1, "b"))))
        }
        val vm = PresetDetailViewModel(repo)
        vm.saveIfDirty()
        assertTrue(repo.upserts.isEmpty(), "未 loaded 零落库")
        vm.load("p1")
        vm.saveIfDirty()
        assertTrue(repo.upserts.isEmpty(), "loaded 但未 dirty 零落库")
        vm.onNameChange("  乙  ")
        vm.onToggleEntry("a", true)
        vm.saveIfDirty()
        val saved = repo.upserts.single()
        assertEquals("p1", saved.id)
        assertEquals("乙", saved.name, "落库前名称 trim")
        assertEquals(vm.uiState.value.entries, saved.entries, "整组聚合 upsert（头 + 全部明细一次重建）")
        assertTrue(saved.entries[0].enabled, "开关改动随整组落库")
        assertFalse(vm.uiState.value.dirty, "落库后脏位复位")
    }

    @Test
    fun `saveIfDirty遇服务端异常返回false保留脏态并回显错误不崩溃`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(preset("p1", "甲", listOf(e(0, "a"))))
            upsertError = IOException("保存超时")
        }
        val vm = PresetDetailViewModel(repo)
        val notices = mutableListOf<AppSnackbarNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { notices += it } }

        vm.load("p1")
        vm.onNameChange("新名称")
        assertFalse(vm.saveIfDirty(), "落库失败返回 false 阻止退出并保留未保存草稿")
        assertTrue(vm.uiState.value.dirty)
        assertEquals("保存超时", vm.uiState.value.errorMessage)
        assertEquals(AppSnackbarNotice("保存超时", AppSnackbarType.Error), notices.last())
    }

    @Test
    fun `同id存在脏编辑时再次load不得覆盖本地改动`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(preset("p1", "远端旧名", listOf(e(0, "a"))))
        }
        val vm = PresetDetailViewModel(repo)
        vm.load("p1")
        vm.onNameChange("本地未保存新名")

        vm.load("p1")

        assertEquals("本地未保存新名", vm.uiState.value.name)
        assertTrue(vm.uiState.value.dirty)
    }

    @Test
    fun `saveIfDirty拒绝空白名称不落库并提示错误`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(preset("p1", "甲", listOf(e(0, "a"))))
        }
        val vm = PresetDetailViewModel(repo)
        val notices = mutableListOf<AppSnackbarNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { notices += it } }

        vm.load("p1")
        vm.onNameChange("   ")
        assertFalse(vm.saveIfDirty(), "空白预设名必须拦截保存")
        assertTrue(repo.upserts.isEmpty())
        assertTrue(vm.uiState.value.dirty)
        assertEquals("请填写预设名称", vm.uiState.value.errorMessage)
        assertEquals(AppSnackbarNotice("请填写预设名称", AppSnackbarType.Error), notices.last())
    }

    @Test
    fun `saveIfDirty期间继续编辑不得清空dirty标记`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repo = FakePresetRepository().apply {
            seed(preset("p1", "甲", listOf(e(0, "a"))))
            upsertGate = gate
        }
        val vm = PresetDetailViewModel(repo)
        vm.load("p1")
        vm.onNameChange("版本一")

        val saveJob = async(start = CoroutineStart.UNDISPATCHED) { vm.saveIfDirty() }
        vm.onNameChange("版本二")
        gate.complete(Unit)

        assertFalse(saveJob.await(), "保存途中发生新编辑时返回 false 阻止直接出栈丢失新改动")
        assertEquals("版本一", repo.upserts.single().name)
        assertTrue(vm.uiState.value.dirty, "保存途中发生的新编辑必须保留 dirty=true")

        // 再次保存后把最新修订落库并清零 dirty
        repo.upsertGate = null
        assertTrue(vm.saveIfDirty())
        assertEquals("版本二", repo.upserts.last().name)
        assertFalse(vm.uiState.value.dirty)
    }

    private companion object {
        const val UUID_PATTERN = """^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"""
    }
}
