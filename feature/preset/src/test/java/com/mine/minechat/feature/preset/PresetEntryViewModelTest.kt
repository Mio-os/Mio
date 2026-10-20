package com.mine.minechat.feature.preset

import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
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

/**
 * [PresetEntryViewModel] 契约单测（纯 JVM，仓库全 fake）：
 * 草稿加载默认回落（null → 4/100/0）与无匹配条目空态 / marker 只读整体跳过保存 /
 * 空白名回落旧值 / 深度顺序文本 toIntOrNull 语义 / 整组聚合仅替换目标条目恰一次 upsert。
 * 本 VM 的 uiState 是 asStateFlow 非派生流，无需订阅 helper。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PresetEntryViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** 预设仓库 fake：只实现被调的 getById / upsert（条目编辑器不消费头表流）。 */
    private class FakePresetRepository : PresetRepository {
        private val byId = mutableMapOf<String, TavernPreset>()
        val upserts = mutableListOf<TavernPreset>()
        override val presets: Flow<List<TavernPreset>> get() = TODO()
        override suspend fun getById(id: String): TavernPreset? = byId[id]
        override suspend fun upsert(preset: TavernPreset) {
            upserts += preset
            byId[preset.id] = preset
        }
        override suspend fun delete(id: String) {
            TODO()
        }

        fun seed(preset: TavernPreset) {
            byId[preset.id] = preset
        }
    }

    private fun entry(
        index: Int,
        identifier: String,
        name: String = identifier,
        content: String = "",
        role: String = "system",
        marker: Boolean = false,
        position: Int? = null,
        depth: Int? = null,
        order: Int? = null,
    ) = PresetEntry(
        entryIndex = index,
        identifier = identifier,
        name = name,
        role = role,
        content = content,
        marker = marker,
        injectionPosition = position,
        injectionDepth = depth,
        injectionOrder = order,
    )

    @Test
    fun `load空注入字段回落默认草稿无匹配条目标记不存在`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(TavernPreset(id = "p1", name = "甲", entries = listOf(entry(0, "e0", name = "N", content = "C", role = "user"))))
        }
        val vm = PresetEntryViewModel(repo)
        vm.load("p1", 0)
        val draft = vm.uiState.value
        assertTrue(draft.loaded)
        assertTrue(draft.exists)
        assertEquals("e0", draft.identifier)
        assertEquals("N", draft.name)
        assertEquals("C", draft.content)
        assertEquals("user", draft.role)
        assertEquals(0, draft.injectionPosition, "injectionPosition=null → 草稿 0（非深度注入）")
        assertEquals("4", draft.injectionDepthText, "injectionDepth=null → 草稿回落显示默认「4」")
        assertEquals("100", draft.injectionOrderText, "injectionOrder=null → 草稿回落显示默认「100」")
        vm.load("p1", 7)
        val miss = vm.uiState.value
        assertTrue(miss.loaded)
        assertFalse(miss.exists, "无匹配条目 → exists=false（编辑器按只读空态渲染）")
        assertEquals(7, miss.entryIndex, "先重置再填充：草稿停在目标下标的空态")
    }

    @Test
    fun `marker条目保存整体跳过零落库`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(TavernPreset(id = "p1", name = "甲", entries = listOf(entry(0, "chatHistory", name = "Chat History", marker = true, content = "旧"))))
        }
        val vm = PresetEntryViewModel(repo)
        vm.load("p1", 0)
        assertTrue(vm.uiState.value.marker)
        vm.onNameChange("改名")
        vm.onContentChange("改内容")
        vm.save()
        assertTrue(repo.upserts.isEmpty(), "marker 条目只读：save 整体跳过（槽位内容由组装期填入，编辑无意义）")
    }

    @Test
    fun `空白名保存回落旧名其余字段原值透传`() = runTest {
        val origin = PresetEntry(
            entryIndex = 0,
            identifier = "e0",
            name = "旧名",
            role = "system",
            content = "旧内容",
            enabled = false,
            injectionPosition = 1,
            injectionDepth = 2,
            injectionOrder = 50,
            systemPrompt = true,
            forbidOverrides = true,
            injectionTrigger = listOf("触发词"),
            mounted = false,
        )
        val repo = FakePresetRepository().apply { seed(TavernPreset(id = "p1", name = "甲", entries = listOf(origin))) }
        val vm = PresetEntryViewModel(repo)
        vm.load("p1", 0)
        vm.onNameChange("   ")
        vm.onContentChange("新内容")
        vm.save()
        assertEquals(
            origin.copy(name = "旧名", content = "新内容"),
            repo.upserts.single().entries.single(),
            "空白名回落旧名；enabled/mounted/systemPrompt/forbidOverrides/injectionTrigger 原值透传（编辑器无这些字段）",
        )
    }

    @Test
    fun `深度顺序文本非法或空落null数字落整型`() = runTest {
        val repo = FakePresetRepository().apply {
            seed(TavernPreset(id = "p1", name = "甲", entries = listOf(entry(0, "e0", name = "N", depth = 2, order = 50))))
        }
        val vm = PresetEntryViewModel(repo)
        vm.load("p1", 0)
        vm.onDepthTextChange("abc")
        vm.onOrderTextChange("xyz")
        vm.save()
        val first = repo.upserts.last().entries.single()
        assertNull(first.injectionDepth, "非数字文本 → null（不深度注入）")
        assertNull(first.injectionOrder, "order 同款：非数字 → null")
        vm.onDepthTextChange("")
        vm.onOrderTextChange("")
        vm.save()
        val second = repo.upserts.last().entries.single()
        assertNull(second.injectionDepth, "空文本 → null")
        assertNull(second.injectionOrder, "order 同款：空 → null")
        vm.onDepthTextChange("7")
        vm.onOrderTextChange("9")
        vm.save()
        val third = repo.upserts.last().entries.single()
        assertEquals(7, third.injectionDepth, "数字文本 → 整型")
        assertEquals(9, third.injectionOrder, "order 同款：数字 → 整型")
        assertEquals(3, repo.upserts.size, "三次保存恰三次 upsert")
    }

    @Test
    fun `保存仅替换目标条目其余与顺序原样恰一次`() = runTest {
        val e0 = PresetEntry(
            entryIndex = 0,
            identifier = "a",
            name = "A",
            content = "CA",
            enabled = false,
            systemPrompt = true,
            injectionPosition = 2,
            injectionDepth = 3,
            injectionOrder = 70,
            mounted = false,
        )
        val e1 = PresetEntry(
            entryIndex = 1,
            identifier = "b",
            name = "B",
            role = "user",
            content = "CB",
            injectionPosition = 1,
            injectionDepth = 2,
            injectionOrder = 50,
        )
        val e2 = PresetEntry(entryIndex = 2, identifier = "chatHistory", name = "C", marker = true)
        val repo = FakePresetRepository().apply { seed(TavernPreset(id = "p1", name = "甲", entries = listOf(e0, e1, e2))) }
        val vm = PresetEntryViewModel(repo)
        vm.load("p1", 1)
        vm.onNameChange("改名")
        vm.onContentChange("新内容")
        vm.save()
        assertEquals(1, repo.upserts.size, "恰一次整组 upsert")
        val saved = repo.upserts.single()
        assertEquals(listOf("a", "b", "chatHistory"), saved.entries.map { it.identifier }, "条目顺序原样")
        assertEquals(e0, saved.entries[0], "非目标条目原样保留")
        assertEquals(e2, saved.entries[2], "非目标条目原样保留")
        assertEquals(e1.copy(name = "改名", content = "新内容"), saved.entries[1], "仅目标条目被替换（其余字段透传）")
        assertEquals(List(3) { it }, saved.entries.map { it.entryIndex }, "entryIndex 原样 0..2")
    }
}
