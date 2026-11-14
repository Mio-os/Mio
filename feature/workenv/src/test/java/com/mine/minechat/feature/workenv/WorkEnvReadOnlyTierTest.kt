package com.mine.minechat.feature.workenv

import com.mine.minechat.core.domain.repository.WorkEnvFileRepository
import com.mine.minechat.core.editor.limit.EditorLimits
import com.mine.minechat.core.model.WorkEnvCapability
import com.mine.minechat.core.model.WorkEnvFileEntry
import com.mine.minechat.core.model.WorkEnvFileText
import com.mine.minechat.core.model.WorkEnvStats
import com.mine.minechat.core.model.text.WindowedTextSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// M1.5 只读档（窗口化分页浏览）回归：
// 核心不变量 = **超可编辑上限的文件绝不为它建可编辑文档**（那等于整份进内存 = OOM），
// 且打开时不得预读任何行，只有翻到某页才读那一页。
@OptIn(ExperimentalCoroutinesApi::class)
class WorkEnvReadOnlyTierTest {

    // 假窗口化源：记下被读过的行区间，验证"按页读、不整份读"
    private class FakeWindowed(
        override val lineCount: Int,
        override val totalBytes: Long = 0,
        override val encodingName: String = "UTF-8",
    ) : WindowedTextSource {
        val reads = mutableListOf<Pair<Int, Int>>()
        var closed = false
        override fun readLines(fromLine: Int, toLine: Int): List<String> {
            reads += fromLine to toLine
            return (fromLine until toLine).map { "L$it" }
        }
        override fun close() { closed = true }
    }

    private class FakeRepo : WorkEnvFileRepository {
        var entries: List<WorkEnvFileEntry> = emptyList()
        var readResult: WorkEnvFileText? = null
        var windowedSource: WindowedTextSource? = null
        override suspend fun listDir(envId: String, relPath: String) = entries
        override suspend fun exportTo(envId: String, relPath: String, dest: java.io.File) = true
        override suspend fun readText(envId: String, relPath: String, maxBytes: Int) = readResult
        override suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray): String? = null
        override suspend fun createEntry(envId: String, relDir: String, name: String, isDirectory: Boolean) = true
        override suspend fun delete(envId: String, relPath: String) = true
        override suspend fun writeText(envId: String, relPath: String, content: String, encodingName: String) = true
        override suspend fun exportZip(envId: String): ByteArray? = null
        override suspend fun openWindowed(envId: String, relPath: String) = windowedSource
        override suspend fun stats(envId: String): WorkEnvStats = WorkEnvStats(0, 0L)
        override suspend fun capabilities(): WorkEnvCapability = TODO()
    }

    private fun entry(size: Long, relPath: String) = WorkEnvFileEntry(
        name = relPath.substringAfterLast('/'),
        relPath = relPath,
        isDirectory = false,
        sizeBytes = size,
        lastModified = 1L,
    )

    // 取一个「落在只读档」的大小：不写死固定值——测试机堆大小不定，
    // 写死会让用例在堆大的机器上落进可编辑档而静默失去意义。
    private fun readOnlySizedBytes(): Long {
        val editable = EditorLimits.editableBytes(Runtime.getRuntime().maxMemory())
        return (editable + (EditorLimits.MAX_READONLY_BYTES - editable) / 2)
            .coerceAtMost(EditorLimits.MAX_READONLY_BYTES - 1)
    }

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `超可编辑上限的文件走只读档且不建可编辑文档`() = runTest {
        val repo = FakeRepo()
        val size = readOnlySizedBytes()
        // 前提校验：这个大小必须真的落在只读档，否则用例失去意义
        assertEquals(
            "ReadOnly",
            EditorLimits.policyFor(size, Runtime.getRuntime().maxMemory()).name,
            "测试前提：size=$size 必须落在只读档",
        )
        repo.entries = listOf(entry(size, "workspace/big.log"))
        val fake = FakeWindowed(lineCount = 5000, totalBytes = size)
        repo.windowedSource = fake
        val vm = WorkEnvFileEditViewModel(repo)
        vm.load("env", "workspace/big.log")

        val viewer = vm.readOnlyState.value
        assertNotNull(viewer, "超上限必须走只读档")
        assertEquals(5000, viewer!!.lineCount)
        assertNotNull(viewer.readOnlyReason, "只读原因必须对用户可见")
        // 关键：绝不为只读档建可编辑文档（否则整份进内存 = OOM）
        assertNull(vm.uiState.value.document, "只读档不得建 EditorDocument")
        // 且没有整份读：打开时一次 readLines 都不该发生
        assertTrue(fake.reads.isEmpty(), "打开时不该预读任何行")
    }

    @Test
    fun `只读档按页读且同页不重复读`() = runTest {
        val repo = FakeRepo()
        repo.entries = listOf(entry(readOnlySizedBytes(), "workspace/big.log"))
        val fake = FakeWindowed(lineCount = 5000)
        repo.windowedSource = fake
        val vm = WorkEnvFileEditViewModel(repo)
        vm.load("env", "workspace/big.log")

        vm.loadReadOnlyPage(0, 0, 200)
        assertEquals(1, fake.reads.size)
        assertEquals(0 to 200, fake.reads[0])

        // 同页再请求：必须命中缓存，不再读盘
        vm.loadReadOnlyPage(0, 0, 200)
        assertEquals(1, fake.reads.size, "同页重复请求必须命中缓存")
        assertEquals(listOf("L0", "L1"), vm.readOnlyState.value!!.pageCache[0]!!.take(2))

        vm.loadReadOnlyPage(3, 600, 800)
        assertEquals(2, fake.reads.size)
        assertEquals(2, vm.readOnlyState.value!!.pageCache.size)
    }

    @Test
    fun `只读档打开失败给出可读原因`() = runTest {
        val repo = FakeRepo()
        repo.entries = listOf(entry(readOnlySizedBytes(), "workspace/big.log"))
        repo.windowedSource = null // 打开失败
        val vm = WorkEnvFileEditViewModel(repo)
        vm.load("env", "workspace/big.log")

        val viewer = vm.readOnlyState.value
        assertNotNull(viewer)
        assertNotNull(viewer!!.errorText, "打开失败必须有可读原因，不能静默空白")
    }

    @Test
    fun `超出只读档上限的文件不当文本打开`() = runTest {
        val repo = FakeRepo()
        repo.entries = listOf(entry(EditorLimits.MAX_READONLY_BYTES + 1, "workspace/huge.bin"))
        val vm = WorkEnvFileEditViewModel(repo)
        vm.load("env", "workspace/huge.bin")

        assertNotNull(vm.uiState.value.errorText, "超上限必须给可读原因")
        assertNull(vm.readOnlyState.value, "超上限不该走只读浏览")
        assertNull(vm.uiState.value.document)
    }

    // 换文件重新 load 时旧只读状态必须清掉（否则会拿上一个文件的缓存渲染新文件）
    @Test
    fun `重新 load 清掉上一个文件的只读状态`() = runTest {
        val repo = FakeRepo()
        repo.entries = listOf(entry(readOnlySizedBytes(), "workspace/big.log"))
        val fake = FakeWindowed(lineCount = 100)
        repo.windowedSource = fake
        val vm = WorkEnvFileEditViewModel(repo)
        vm.load("env", "workspace/big.log")
        assertNotNull(vm.readOnlyState.value)

        // 换成小文件：应回到可编辑分支且只读态清空
        repo.entries = listOf(entry(10, "workspace/small.txt"))
        repo.readResult = WorkEnvFileText(text = "hi", totalBytes = 10)
        vm.load("env", "workspace/small.txt")

        assertNull(vm.readOnlyState.value, "换文件后不得残留上一个文件的只读态")
        assertNotNull(vm.uiState.value.document)
        assertTrue(fake.closed, "旧窗口化源必须被关闭")
    }
}
