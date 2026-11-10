package com.mine.minechat.feature.worldbook

import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

// WorldBookViewModel 契约单测（纯 JVM，仓库全 fake；Mapper/Writer 用真实现走全链路）。
// 覆盖：新建默认名 / 导入兜底失败零写入 / 无名回落 / 导出文件名回传。
@OptIn(ExperimentalCoroutinesApi::class)
class WorldBookViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // 真仓库语义对齐：upsert 整组原子替换，落库后全局头列表流自动刷新。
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
            globalWorldBooks.value = books.values
                .filter { it.ownerAssistantId == null }
                .map { it.copy(entries = emptyList()) }
        }
        override suspend fun delete(id: String): Unit = TODO()
    }

    // 无书名、含单条目的真实 ST 独立 lorebook JSON 样例。
    private val stLorebookNoName = """
        {
          "entries": {
            "0": {
              "uid": 0,
              "key": ["Alpha", "阿尔法"],
              "keysecondary": ["Beta"],
              "comment": "主角设定",
              "content": "阿尔法是一名旅行者。",
              "constant": false,
              "selective": true,
              "selectiveLogic": 0,
              "order": 105,
              "position": 0,
              "depth": 4,
              "role": 0,
              "probability": 100,
              "useProbability": false,
              "disable": true,
              "extensions": { "match_whole_words": true, "case_sensitive": false }
            }
          }
        }
    """.trimIndent()

    // 打开 WhileSubscribed 订阅（无订阅者时 uiState.value 停在初值）。
    private fun kotlinx.coroutines.test.TestScope.subscribe(vararg vms: WorldBookViewModel) = vms.forEach { vm ->
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }
    }

    @Test
    fun `新建空白名回落默认书名零条目并回传整书`() = runTest {
        val repo = FakeWorldBookRepository()
        val vm = WorldBookViewModel(repo)
        var createdId = ""
        vm.onCreate("   ", onCreated = { createdId = it.id })
        val saved = repo.upserts.single()
        assertEquals("新建世界书", saved.name, "空白名 trim 后回落「新建世界书」")
        assertTrue(saved.entries.isEmpty(), "新建书零条目")
        assertEquals(createdId, saved.id, "落库 id 与 onCreated 回传整书一致（供导航跳详情 + 首帧兜底快照）")
        assertTrue(createdId.isNotBlank(), "新行铸新 id 而非复用调用方值")
    }

    @Test
    fun `导入非对象根失败回调零写入`() = runTest {
        val repo = FakeWorldBookRepository()
        val vm = WorldBookViewModel(repo)
        var ok = true
        vm.onImport(Json.parseToJsonElement("[1, 2]"), fallbackName = "x") { ok = it }
        assertFalse(ok, "数组根在 jsonObject 处抛 → runCatching 兜住经 onResult 回 false 交 Screen 提示")
        assertTrue(repo.upserts.isEmpty(), "失败路径绝不落库（半成品书不得入库）")
    }

    @Test
    fun `导入无书名回落导入世界书并经真mapper落库`() = runTest {
        val repo = FakeWorldBookRepository()
        val vm = WorldBookViewModel(repo)
        subscribe(vm)
        var ok = false
        vm.onImport(Json.parseToJsonElement(stLorebookNoName), fallbackName = "   ") { ok = it }
        assertTrue(ok, "合法 lorebook JSON 映射成功")
        val saved = repo.upserts.single()
        assertEquals("导入世界书", saved.name, "JSON 无 name 且 fallbackName 空白 → VM 回落「导入世界书」")
        val entry = saved.entries.single()
        assertEquals("主角设定", entry.title, "真 StLorebookMapper 路径：comment → title")
        assertEquals(listOf("Alpha", "阿尔法"), entry.keys, "key 数组 → 主关键词")
        assertFalse(entry.enabled, "真 StLorebookMapper 路径：disable 反语义 → enabled=false")
        assertEquals("导入世界书", vm.uiState.value.books.single().name, "落库后全局头列表流自动刷新（fake 对齐真仓库）")
    }

    @Test
    fun `导出就绪回传书名文件名缺失书无回调`() = runTest {
        val repo = FakeWorldBookRepository()
        repo.books["b1"] = WorldBook(id = "b1", name = "设定集")
        val vm = WorldBookViewModel(repo)
        var fileName: String? = null
        vm.onExport("nope") { fileName = it }
        assertNull(fileName, "书不存在 → 早退，不拉起 SAF 选择器")
        vm.onExport("b1") { fileName = it }
        assertEquals("设定集.json", fileName, "文件名 = 书名 + .json（SAF CreateDocument 建议名）")
    }
}
