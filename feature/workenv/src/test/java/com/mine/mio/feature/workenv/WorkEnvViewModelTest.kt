package com.mine.mio.feature.workenv

import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.core.model.WorkEnv
import com.mine.mio.core.model.WorkEnvCapability
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.WorkEnvFileText
import com.mine.mio.core.model.WorkEnvStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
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

// WorkEnvViewModel 契约单测（纯 JVM，仓库全 fake）：列表 × stats 合并 + 新建校验 + 删除弹窗状态机。
// Main 落 UnconfinedTestDispatcher；uiState 是 WhileSubscribed stateIn，断言前先订阅。
@OptIn(ExperimentalCoroutinesApi::class)
class WorkEnvViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeWorkEnvRepository : WorkEnvRepository {
        override val workEnvs = MutableStateFlow<List<WorkEnv>>(emptyList())
        val creates = mutableListOf<String>()
        val deletes = mutableListOf<String>()
        override suspend fun getById(id: String): WorkEnv? = null
        override suspend fun create(name: String): WorkEnv {
            creates += name
            val env = WorkEnv(id = "new-${creates.size}", name = name)
            workEnvs.value = workEnvs.value + env // 对齐真仓库：落库自动回流
            return env
        }
        override suspend fun rename(id: String, name: String): Unit = TODO()
        override suspend fun delete(id: String) {
            deletes += id
            workEnvs.value = workEnvs.value.filterNot { it.id == id } // 对齐真仓库：落库自动回流
        }
    }

    private class FakeWorkEnvFileRepository : WorkEnvFileRepository {
        val statsResults = mutableMapOf<String, WorkEnvStats>()
        override suspend fun listDir(envId: String, relPath: String): List<WorkEnvFileEntry>? = TODO()
        override suspend fun exportTo(envId: String, relPath: String, dest: java.io.File): Boolean = true
        override suspend fun readText(envId: String, relPath: String, maxBytes: Int): WorkEnvFileText? = TODO()
        override suspend fun importFile(envId: String, relDir: String, name: String, bytes: ByteArray): String? = TODO()
        override suspend fun createEntry(envId: String, relDir: String, name: String, isDirectory: Boolean): Boolean = TODO()
        override suspend fun delete(envId: String, relPath: String): Boolean = TODO()
        override suspend fun writeText(
            envId: String,
            relPath: String,
            content: String,
            encodingName: String,
        ): Boolean = TODO()
        override suspend fun exportZip(envId: String): ByteArray? = TODO()
        override suspend fun openWindowed(
            envId: String,
            relPath: String,
        ): com.mine.mio.core.model.text.WindowedTextSource? = TODO()
        override suspend fun stats(envId: String): WorkEnvStats = statsResults[envId] ?: WorkEnvStats(0, 0L)
        override suspend fun capabilities(): WorkEnvCapability = TODO()
    }

    private fun env(id: String) = WorkEnv(id = id, name = "名-$id", createdAt = 1L)

    // 打开 WhileSubscribed 订阅（无订阅者时 uiState.value 停在初值）。
    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: WorkEnvViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }
    }

    @Test
    fun `空列表直接给空摘要流不挂不崩`() = runTest {
        val vm = WorkEnvViewModel(FakeWorkEnvRepository(), FakeWorkEnvFileRepository())
        subscribe(vm)
        assertEquals(emptyList<WorkEnvSummary>(), vm.uiState.value.summaries, "空列表短路 flowOf(emptyList())，combine 零参不炸")
    }

    @Test
    fun `两个环境各自stats按序合并进摘要`() = runTest {
        val repo = FakeWorkEnvRepository().apply { workEnvs.value = listOf(env("a"), env("b")) }
        val fileRepo = FakeWorkEnvFileRepository().apply {
            statsResults["a"] = WorkEnvStats(2, 100L)
            statsResults["b"] = WorkEnvStats(3, 200L)
        }
        val vm = WorkEnvViewModel(repo, fileRepo)
        subscribe(vm)
        val s = vm.uiState.value.summaries
        assertEquals(listOf("a", "b"), s.map { it.workEnv.id }, "按仓库列表顺序（createdAt 倒排由仓库保证）")
        assertEquals(WorkEnvStats(2, 100L), s[0].stats, "stats 是一次性快照，随列表流各 env 携带")
        assertEquals(WorkEnvStats(3, 200L), s[1].stats)
    }

    @Test
    fun `创建全空白名拦截不落库弹窗保持开`() = runTest {
        val repo = FakeWorkEnvRepository()
        val vm = WorkEnvViewModel(repo, FakeWorkEnvFileRepository())
        subscribe(vm)
        vm.onCreateClick()
        vm.onCreateNameChange("   ")
        vm.onCreateConfirm()
        assertTrue(repo.creates.isEmpty(), "全空白不落库")
        assertTrue(vm.uiState.value.showCreateDialog, "弹窗保持打开等用户重输")
    }

    @Test
    fun `创建合法名trim落库弹窗关闭`() = runTest {
        val repo = FakeWorkEnvRepository()
        val vm = WorkEnvViewModel(repo, FakeWorkEnvFileRepository())
        subscribe(vm)
        vm.onCreateClick()
        vm.onCreateNameChange("  x ")
        vm.onCreateConfirm()
        assertEquals(listOf("x"), repo.creates, "trim 后以净名落库")
        assertFalse(vm.uiState.value.showCreateDialog, "确认即关弹窗")
    }

    @Test
    fun `删除确认删目标id弹窗全重置`() = runTest {
        val repo = FakeWorkEnvRepository()
        val vm = WorkEnvViewModel(repo, FakeWorkEnvFileRepository())
        subscribe(vm)
        vm.onDeleteRequest(WorkEnvSummary(env("a"), WorkEnvStats(1, 10L)))
        assertEquals(env("a"), vm.uiState.value.deleteTarget?.workEnv)
        vm.onDeleteConfirm()
        assertEquals(listOf("a"), repo.deletes, "删的是暂存目标 id")
        val s = vm.uiState.value
        assertNull(s.deleteTarget, "确认后弹窗态整体复位（删除弹窗可见性即 deleteTarget 非空派生态）")
    }

    @Test
    fun `容器状态流尚未发射时不阻塞列表首帧与新建刷新`() = runTest {
        val silentLinuxEnv = object : LinuxEnvRepository {
            override val defaultContainerUrl: String = ""
            override val status: Flow<Map<String, LinuxEnvStatus>> = flow { kotlinx.coroutines.awaitCancellation() }
            override val installFailures: Flow<Map<String, String>> = emptyFlow()
            override suspend fun install(envId: String, url: String): String? = null
            override fun startInstall(envId: String, url: String): Boolean = false
            override fun clearInstallFailure(envId: String) = Unit
            override suspend fun reinstall(envId: String, url: String): String? = null
            override suspend fun uninstall(envId: String): String? = null
            override suspend fun imageInfo(envId: String): RootfsImageInfo? = null
            override fun statusOf(envId: String): LinuxEnvStatus = LinuxEnvStatus.NotInstalled
            override fun containerPath(envId: String): String = ""
        }
        val repo = FakeWorkEnvRepository().apply { workEnvs.value = listOf(env("existing")) }
        val vm = WorkEnvViewModel(repo, FakeWorkEnvFileRepository(), silentLinuxEnv)
        subscribe(vm)

        assertTrue(vm.uiState.value.loaded, "即便 linuxEnvRepo.status 未发射首帧，列表也绝不可卡骨架占位")
        assertEquals(listOf("existing"), vm.uiState.value.summaries.map { it.workEnv.id })

        vm.onCreateClick()
        vm.onCreateNameChange("Rust新建")
        vm.onCreateConfirm()
        assertEquals(listOf("existing", "new-1"), vm.uiState.value.summaries.map { it.workEnv.id })
    }
}
