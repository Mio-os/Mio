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

// WorldBookEntryViewModel 契约单测（纯 JVM，仓库全 fake）：load 灌草稿 / save 清洗回落 / 守卫零落库 / 整组覆盖。
@OptIn(ExperimentalCoroutinesApi::class)
class WorldBookEntryViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // 真仓库语义对齐：upsert 整组原子替换，getById 返回完整聚合。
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

    private fun entry(entryId: String, keys: List<String> = listOf(entryId), depth: Int = 4, probability: Int = 100) =
        WorldBookEntry(entryId = entryId, title = entryId, keys = keys, depth = depth, probability = probability)

    private fun seeded(vararg entries: WorldBookEntry) = FakeWorldBookRepository().apply {
        books["b"] = WorldBook(id = "b", name = "书", entries = entries.toList())
    }

    private fun bookEntries(repo: FakeWorldBookRepository) = repo.books["b"]!!.entries

    @Test
    fun `书或条目不存在时置loaded且exists为假`() = runTest {
        // 回归：这两条路径必须置 loaded=true、exists=false，否则页面的空态提示不可达。
        val repo = seeded(entry("e1"))

        val missingBook = WorldBookEntryViewModel(repo)
        missingBook.load("不存在的书", "e1")
        with(missingBook.uiState.value) {
            assertTrue(loaded, "必须置 loaded：否则页面无从判断「已加载但不存在」")
            assertFalse(exists, "书不存在 ⇒ exists 必须为假")
        }

        val missingEntry = WorldBookEntryViewModel(repo)
        missingEntry.load("b", "不存在的条目")
        with(missingEntry.uiState.value) {
            assertTrue(loaded, "条目不存在同样要置 loaded")
            assertFalse(exists)
        }
    }
    @Test
    fun `load灌草稿多键按行拼接数字转文本`() = runTest {
        val repo = seeded(entry("e1", keys = listOf("a", "b"), depth = 4))
        val vm = WorldBookEntryViewModel(repo)
        vm.load("b", "e1")
        val s = vm.uiState.value
        assertTrue(s.loaded && s.exists, "聚合命中条目（书在、条目在）")
        assertEquals("e1", s.title)
        assertEquals("a\nb", s.keysText, "keys 列表按行拼接为草稿（一行一键）")
        assertEquals("4", s.depthText, "depth 数值转草稿文本（数字字段全以 String 草稿持有）")
    }

    @Test
    fun `save清洗关键字草稿trim并滤空行`() = runTest {
        val repo = seeded(entry("e1", keys = listOf("旧键")))
        val vm = WorldBookEntryViewModel(repo)
        vm.load("b", "e1")
        vm.onKeysTextChange(" a \n\nb\n")
        vm.save()
        assertEquals(listOf("a", "b"), bookEntries(repo).single().keys, "按行拆分 + 逐行 trim + 滤空行（空行不铸键）")
    }

    @Test
    fun `深度草稿非法回落旧值数字生效`() = runTest {
        val repo = seeded(entry("e1", depth = 4))
        val vm = WorldBookEntryViewModel(repo)
        vm.load("b", "e1")
        vm.onDepthTextChange("abc")
        vm.save()
        assertEquals(4, bookEntries(repo).single().depth, "非数字回落库中原值（输入过程态不落库）")
        vm.onDepthTextChange("3")
        vm.save()
        assertEquals(3, bookEntries(repo).single().depth, "合法数字生效")
    }

    @Test
    fun `概率草稿钳制上下界非法回落旧值`() = runTest {
        val repo = seeded(entry("e1", probability = 50))
        val vm = WorldBookEntryViewModel(repo)
        vm.load("b", "e1")
        vm.onProbabilityTextChange("abc")
        vm.save()
        assertEquals(50, bookEntries(repo).single().probability, "非数字回落库中原值")
        vm.onProbabilityTextChange("150")
        vm.save()
        assertEquals(100, bookEntries(repo).single().probability, "超上界钳到 100")
        vm.onProbabilityTextChange("-5")
        vm.save()
        assertEquals(0, bookEntries(repo).single().probability, "破下界钳到 0")
    }

    @Test
    fun `未load或条目已删save零落库`() = runTest {
        val repo = seeded(entry("e1"), entry("e2"))
        val vm = WorldBookEntryViewModel(repo)
        vm.save()
        assertTrue(repo.upserts.isEmpty(), "未 load（loaded=false）→ 守卫早退零落库")
        vm.load("b", "e1")
        // 条目在别处被删（整组重建不含 e1）
        repo.books["b"] = WorldBook(id = "b", name = "书", entries = listOf(entry("e2")))
        vm.save()
        assertTrue(repo.upserts.isEmpty(), "条目已删（indexOfFirst 落空）→ 零落库，返回不误建新条目")
    }

    @Test
    fun `save只覆盖目标条目整组一次落库`() = runTest {
        val other = entry("e2")
        val target = WorldBookEntry(
            entryId = "e1",
            title = "旧题",
            keys = listOf("旧键"),
            content = "旧内容",
        )
        val repo = seeded(target, other)
        val vm = WorldBookEntryViewModel(repo)
        vm.load("b", "e1")
        vm.onTitleChange("  新题  ")
        vm.onContentChange("新内容")
        vm.onConstantChange(true)
        vm.save()
        assertEquals(1, repo.upserts.size, "整书聚合一次 upsert（绝无逐条写）")
        val saved = repo.upserts.single()
        assertEquals(listOf("e1", "e2"), saved.entries.map { it.entryId }, "整组保持（getById 覆盖目标而非页面数据重建）")
        val t = saved.entries.first { it.entryId == "e1" }
        assertEquals("新题", t.title, "title 落库前 trim")
        assertEquals("新内容", t.content)
        assertTrue(t.constant, "开关草稿回写")
        assertEquals(other, saved.entries.first { it.entryId == "e2" }, "兄弟条目原样不动（绝不清空其他条目）")
    }

    // ── 回归：输入框放大接入后「进全屏编辑器再返回」不得清掉未落库草稿 ──
    // 病因：本页返回时重建 Composition，LaunchedEffect(bookId, entryId) 重跑 load()；
    // 若无条件重置 uiState 再读库，编辑器改好但尚未 save() 的草稿会被库里旧值覆盖
    // （真机表现：返回后条目内容空了 / 没更新）。load 必须是「同一条目幂等」。
    @Test
    fun `重复load同一条目不清掉未落库草稿`() = runTest {
        val repo = seeded(WorldBookEntry(entryId = "e1", title = "e1", keys = listOf("k"), content = "库里原文"))
        val vm = WorldBookEntryViewModel(repo)
        vm.load("b", "e1")
        assertEquals("库里原文", vm.uiState.value.content)

        // 模拟在编辑器里改过（尚未落库）
        vm.onContentChange("编辑器里改的新内容")

        // 模拟从编辑器返回 → 页面重建 → LaunchedEffect 再次触发 load
        vm.load("b", "e1")

        assertEquals("编辑器里改的新内容", vm.uiState.value.content, "重复 load 同条目必须保住未落库草稿")
        assertTrue(repo.upserts.isEmpty(), "此时仍未落库（用户没离开本页）")
    }

    @Test
    fun `切换到另一条目仍然重新加载`() = runTest {
        val repo = seeded(
            WorldBookEntry(entryId = "e1", title = "e1", keys = listOf("k1"), content = "内容e1"),
            WorldBookEntry(entryId = "e2", title = "e2", keys = listOf("k2"), content = "内容e2"),
        )
        val vm = WorldBookEntryViewModel(repo)
        vm.load("b", "e1")
        vm.onContentChange("改过的 e1")
        vm.load("b", "e2")
        assertEquals("内容e2", vm.uiState.value.content, "换条目必须重读库，不能保留上一条草稿")
    }
}
