package com.mine.minechat.feature.worldbook

import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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
 * [WorldBookDetailViewModel] 契约单测（纯 JVM，仓库全 fake）：
 * 展示序（sortOrder 升序 + keyCount 摘要）/ 新建条目排序值接续最大值 /
 * 拖拽内存态（越界守卫、合法换序只改内存）/ 拖拽结束按 UI 下标重写 sortOrder /
 * 头部草稿 saveIfDirty / 条目级全聚合读写（启停、删除绝不清空兄弟条目）。
 * uiState 为普通 MutableStateFlow.asStateFlow（非 stateIn），直接 .value 断言。
 * 种子直接写 fake 内存表（不经 upsert），保证「零落库」断言口径绝对干净。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorldBookDetailViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** 真仓库语义对齐：upsert = 头表+明细整组原子替换，getById 返回完整聚合。 */
    private class FakeWorldBookRepository : WorldBookRepository {
        val books = mutableMapOf<String, WorldBook>()
        override val globalWorldBooks = MutableStateFlow<List<WorldBook>>(emptyList())
        val upserts = mutableListOf<WorldBook>()
        override suspend fun ensurePrivateBook(assistantId: String): String = TODO()
        override suspend fun getById(id: String): WorldBook? = books[id]
        override suspend fun getByIds(ids: List<String>): List<WorldBook> = TODO()
        override suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook> = TODO()
        override suspend fun upsert(worldBook: WorldBook) {
            upserts += worldBook
            books[worldBook.id] = worldBook
        }
        override suspend fun delete(id: String): Unit = TODO()
    }

    private fun entry(id: String, sortOrder: Int, keys: List<String> = listOf(id), enabled: Boolean = true) =
        WorldBookEntry(entryId = id, title = id, keys = keys, sortOrder = sortOrder, enabled = enabled)

    private fun seeded(entries: List<WorldBookEntry>) = FakeWorldBookRepository().apply {
        books["b"] = WorldBook(id = "b", name = "书b", entries = entries)
    }

    @Test
    fun `load后展示按sortOrder升序并带keyCount摘要`() = runTest {
        val repo = seeded(
            listOf(
                entry("a", 5, keys = listOf("k1", "k2", "k3")),
                entry("b", 1, keys = listOf("k")),
                entry("c", 3),
            )
        )
        val vm = WorldBookDetailViewModel(repo)
        vm.load("b")
        val s = vm.uiState.value
        assertTrue(s.loaded, "聚合取回完成才亮列表（无残影空态）")
        assertEquals(listOf("b", "c", "a"), s.entries.map { it.entryId }, "展示序按 sortOrder 升序（[5,1,3]→[1,3,5]，存储序与展示序解耦）")
        assertEquals(listOf(1, 3, 5), s.entries.map { it.sortOrder })
        assertEquals(listOf(1, 1, 3), s.entries.map { it.keyCount }, "keyCount 汇总各条目 keys 数量（卡片摘要）")
        assertFalse(s.dirty, "load 不置脏")
    }

    @Test
    fun `新建条目排序值接续最大空书取100`() = runTest {
        val repo = seeded(listOf(entry("x", 105)))
        val vm = WorldBookDetailViewModel(repo)
        vm.load("b")
        var created = ""
        vm.onCreateEntry { created = it }
        val newEntry = repo.upserts.single().entries.last()
        assertEquals(106, newEntry.sortOrder, "排序值 = 现有最大 105 + 1（接续不撞号）")
        assertEquals(created, newEntry.entryId, "onCreated 回传新 entryId 供跳转编辑")
        val repo2 = seeded(emptyList())
        val vm2 = WorldBookDetailViewModel(repo2)
        vm2.load("b")
        vm2.onCreateEntry { }
        assertEquals(100, repo2.upserts.single().entries.single().sortOrder, "空书 maxOfOrNull 为 null → 99+1=100（ST 默认 order）")
    }

    @Test
    fun `拖拽越界不动合法换序只改内存`() = runTest {
        val repo = seeded(listOf(entry("a", 0), entry("b", 1), entry("c", 2)))
        val vm = WorldBookDetailViewModel(repo)
        vm.load("b")
        vm.onMove(-1, 1)
        vm.onMove(0, 99)
        assertEquals(listOf("a", "b", "c"), vm.uiState.value.entries.map { it.entryId }, "越界下标原样不动（守卫不炸不换序）")
        vm.onMove(0, 2)
        assertEquals(listOf("b", "c", "a"), vm.uiState.value.entries.map { it.entryId }, "合法换位即时生效（UI 跟手）")
        assertTrue(repo.upserts.isEmpty(), "拖拽全程零落库（跟手与写库竞态隔离）")
    }

    @Test
    fun `拖拽结束按下标重写sortOrder未变零写`() = runTest {
        // 种子 sortOrder 恰为下标（0,1,2）：未拖时「按下标重写 == 原聚合」→ 命中零写早退
        val repo = seeded(listOf(entry("a", 0), entry("b", 1), entry("c", 2)))
        val vm = WorldBookDetailViewModel(repo)
        vm.load("b")
        vm.onDragFinished()
        assertTrue(repo.upserts.isEmpty(), "顺序未变（拖回原位/误触发）→ 跳过无谓写库")
        vm.onMove(0, 2)
        vm.onDragFinished()
        val saved = repo.upserts.single()
        assertEquals(listOf("b", "c", "a"), saved.entries.map { it.entryId }, "落库序 = 拖后 UI 序")
        assertEquals(listOf(0, 1, 2), saved.entries.map { it.sortOrder }, "sortOrder 按 UI 下标全量重写（对齐 ST insertion_order 语义）")
        assertEquals(listOf(0, 1, 2), vm.uiState.value.entries.map { it.sortOrder }, "UI 行序号同步重写（下次拖拽基准正确）")
    }

    @Test
    fun `saveIfDirty无改动零写改名整书落库条目原样`() = runTest {
        val entries = listOf(entry("a", 0), entry("b", 1))
        val repo = seeded(entries)
        val vm = WorldBookDetailViewModel(repo)
        vm.load("b")
        vm.saveIfDirty()
        assertTrue(repo.upserts.isEmpty(), "dirty=false 离开页面零写（无谓 IO 不做）")
        vm.onNameChange("新名")
        assertTrue(vm.uiState.value.dirty, "改名即置脏")
        vm.saveIfDirty()
        val saved = repo.upserts.single()
        assertEquals("新名", saved.name, "头部草稿冲刷落库")
        assertEquals(entries, saved.entries, "条目原样透传（头部冲刷绝不动明细）")
        assertFalse(vm.uiState.value.dirty, "冲刷后 dirty 复位（防二次写）")
    }

    @Test
    fun `启停与删除条目走全聚合绝不清空兄弟`() = runTest {
        val other = entry("other", 1)
        val target = entry("target", 0, enabled = true)
        val repo = seeded(listOf(target, other))
        val vm = WorldBookDetailViewModel(repo)
        vm.load("b")
        vm.onToggleEntry("target", false)
        val toggled = repo.upserts.single()
        assertEquals("b", toggled.id, "upsert 收到的是整本全聚合（getById→改entries→upsert）")
        assertFalse(toggled.entries.first { it.entryId == "target" }.enabled, "目标条目启停生效")
        assertEquals(other, toggled.entries.first { it.entryId == "other" }, "兄弟条目原样透传（绝非页面头 upsert 清空 entries）")
        vm.onDeleteEntry("target")
        val deleted = repo.upserts.last()
        assertEquals(listOf("other"), deleted.entries.map { it.entryId }, "删除只移除目标条目")
        assertEquals(listOf("other"), vm.uiState.value.entries.map { it.entryId }, "UI 列表同步刷新")
    }
}
