package com.mine.mio.feature.container

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ActiveServerStatus
import com.mine.mio.core.domain.remote.RemoteProbeSummary
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.ContainerRuntimeRepository
import com.mine.mio.core.domain.repository.ContainerFileRepository
import com.mine.mio.core.domain.repository.ContainerRepository
import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.ContainerCapability
import com.mine.mio.core.model.ContainerFileEntry
import com.mine.mio.core.model.ContainerFileText
import com.mine.mio.core.model.ContainerStats
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException

// ContainerViewModel 契约单测（纯 JVM，仓库全 fake）：列表 × stats 合并 + 新建校验 + 删除弹窗状态机。
// Main 落 UnconfinedTestDispatcher；uiState 是 WhileSubscribed stateIn，断言前先订阅。
@OptIn(ExperimentalCoroutinesApi::class)
class ContainerViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeContainerRepository : ContainerRepository {
        override val containers = MutableStateFlow<List<Container>>(emptyList())
        val creates = mutableListOf<String>()
        val deletes = mutableListOf<String>()
        var createError: Throwable? = null
        var deleteError: Throwable? = null
        override suspend fun getById(id: String): Container? = null
        override suspend fun create(name: String): Container {
            createError?.let { throw it }
            creates += name
            val env = Container(id = "new-${creates.size}", name = name)
            containers.value = containers.value + env // 对齐真仓库：落库自动回流
            return env
        }
        override suspend fun rename(id: String, name: String): Unit = TODO()
        override suspend fun delete(id: String) {
            deleteError?.let { throw it }
            deletes += id
            containers.value = containers.value.filterNot { it.id == id } // 对齐真仓库：落库自动回流
        }
    }

    private class FakeContainerFileRepository : ContainerFileRepository {
        val statsResults = mutableMapOf<String, ContainerStats>()
        var onStats: (suspend (String) -> ContainerStats)? = null
        var capabilityResult = ContainerCapability(abi = "arm64-v8a", ripgrep = false, toybox = false, supportsContainer = true)
        var capabilitiesCalls = 0
        override suspend fun listDir(envId: String, relPath: String): List<ContainerFileEntry>? = TODO()
        override suspend fun exportTo(envId: String, relPath: String, dest: java.io.File): Boolean = true
        override suspend fun readText(envId: String, relPath: String, maxBytes: Int): ContainerFileText? = TODO()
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
        override suspend fun stats(envId: String): ContainerStats =
            onStats?.invoke(envId) ?: statsResults[envId] ?: ContainerStats(0, 0L)
        override suspend fun capabilities(): ContainerCapability {
            capabilitiesCalls++
            return capabilityResult
        }
    }

    private fun env(id: String) = Container(id = id, name = "名-$id", createdAt = 1L)

    // 打开 WhileSubscribed 订阅（无订阅者时 uiState.value 停在初值）。
    private fun kotlinx.coroutines.test.TestScope.subscribe(vm: ContainerViewModel) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }
    }

    @Test
    fun `空列表直接给空摘要流不挂不崩`() = runTest {
        val vm = ContainerViewModel(FakeContainerRepository(), FakeContainerFileRepository())
        subscribe(vm)
        assertEquals(emptyList<ContainerSummary>(), vm.uiState.value.summaries, "空列表短路 flowOf(emptyList())，combine 零参不炸")
    }

    @Test
    fun `两个环境各自stats按序合并进摘要`() = runTest {
        val repo = FakeContainerRepository().apply { containers.value = listOf(env("a"), env("b")) }
        val fileRepo = FakeContainerFileRepository().apply {
            statsResults["a"] = ContainerStats(2, 100L)
            statsResults["b"] = ContainerStats(3, 200L)
        }
        val vm = ContainerViewModel(repo, fileRepo)
        subscribe(vm)
        val s = vm.uiState.value.summaries
        assertEquals(listOf("a", "b"), s.map { it.container.id }, "按仓库列表顺序（createdAt 倒排由仓库保证）")
        assertEquals(ContainerStats(2, 100L), s[0].stats, "stats 是一次性快照，随列表流各 env 携带")
        assertEquals(ContainerStats(3, 200L), s[1].stats)
    }

    @Test
    fun `创建全空白名拦截不落库弹窗保持开`() = runTest {
        val repo = FakeContainerRepository()
        val vm = ContainerViewModel(repo, FakeContainerFileRepository())
        subscribe(vm)
        vm.onCreateClick()
        vm.onCreateNameChange("   ")
        vm.onCreateConfirm()
        assertTrue(repo.creates.isEmpty(), "全空白不落库")
        assertTrue(vm.uiState.value.showCreateDialog, "弹窗保持打开等用户重输")
    }

    @Test
    fun `创建合法名trim落库弹窗关闭`() = runTest {
        val repo = FakeContainerRepository()
        val vm = ContainerViewModel(repo, FakeContainerFileRepository())
        subscribe(vm)
        vm.onCreateClick()
        vm.onCreateNameChange("  x ")
        vm.onCreateConfirm()
        assertEquals(listOf("x"), repo.creates, "trim 后以净名落库")
        assertFalse(vm.uiState.value.showCreateDialog, "确认即关弹窗")
    }

    @Test
    fun `删除确认删目标id弹窗全重置`() = runTest {
        val repo = FakeContainerRepository()
        val vm = ContainerViewModel(repo, FakeContainerFileRepository())
        subscribe(vm)
        vm.onDeleteRequest(ContainerSummary(env("a"), ContainerStats(1, 10L)))
        assertEquals(env("a"), vm.uiState.value.deleteTarget?.container)
        vm.onDeleteConfirm()
        assertEquals(listOf("a"), repo.deletes, "删的是暂存目标 id")
        val s = vm.uiState.value
        assertNull(s.deleteTarget, "确认后弹窗态整体复位（删除弹窗可见性即 deleteTarget 非空派生态）")
    }

    @Test
    fun `容器状态流尚未发射时不阻塞列表首帧与新建刷新`() = runTest {
        val silentContainerRuntime = object : ContainerRuntimeRepository {
            override val defaultContainerUrl: String = ""
            override val status: Flow<Map<String, ContainerRuntimeStatus>> = flow { kotlinx.coroutines.awaitCancellation() }
            override val installFailures: Flow<Map<String, String>> = emptyFlow()
            override suspend fun install(envId: String, url: String): String? = null
            override fun startInstall(envId: String, url: String): Boolean = false
            override fun clearInstallFailure(envId: String) = Unit
            override suspend fun reinstall(envId: String, url: String): String? = null
            override suspend fun uninstall(envId: String): String? = null
            override suspend fun imageInfo(envId: String): RootfsImageInfo? = null
            override fun statusOf(envId: String): ContainerRuntimeStatus = ContainerRuntimeStatus.NotInstalled
            override fun containerPath(envId: String): String = ""
        }
        val repo = FakeContainerRepository().apply { containers.value = listOf(env("existing")) }
        val vm = ContainerViewModel(repo, FakeContainerFileRepository(), silentContainerRuntime)
        subscribe(vm)

        assertTrue(vm.uiState.value.loaded, "即便 containerRuntimeRepo.status 未发射首帧，列表也绝不可卡骨架占位")
        assertEquals(listOf("existing"), vm.uiState.value.summaries.map { it.container.id })

        vm.onCreateClick()
        vm.onCreateNameChange("Rust新建")
        vm.onCreateConfirm()
        assertEquals(listOf("existing", "new-1"), vm.uiState.value.summaries.map { it.container.id })
    }

    @Test
    fun `反例：增删异常与容器流故障不崩溃且切换节点重置统计与能力缓存`() = runTest {
        val activeState = MutableStateFlow(ActiveServerState(activeNodeId = "local", status = ActiveServerStatus.LOCAL))
        val nodesController = object : ServerNodesController {
            override val nodes = MutableStateFlow<List<RemoteServerNode>>(emptyList())
            override val activeState = activeState
            override suspend fun probe(draft: RemoteServerNodeDraft): Result<RemoteProbeSummary> = Result.failure(UnsupportedOperationException())
            override suspend fun saveNode(draft: RemoteServerNodeDraft): Result<RemoteServerNode> = Result.failure(UnsupportedOperationException())
            override suspend fun deleteNode(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun switchToLocal(): Result<ActiveServerState> = Result.success(activeState.value)
            override suspend fun switchToNode(id: String): Result<ActiveServerState> = Result.success(activeState.value)
        }
        val failingContainerRuntime = object : ContainerRuntimeRepository {
            override val defaultContainerUrl: String = ""
            override val status: Flow<Map<String, ContainerRuntimeStatus>> = flow { throw IOException("status stream broken") }
            override val installFailures: Flow<Map<String, String>> = emptyFlow()
            override suspend fun install(envId: String, url: String): String? = null
            override fun startInstall(envId: String, url: String): Boolean = false
            override fun clearInstallFailure(envId: String) = Unit
            override suspend fun reinstall(envId: String, url: String): String? = null
            override suspend fun uninstall(envId: String): String? = null
            override suspend fun imageInfo(envId: String): RootfsImageInfo? = null
            override fun statusOf(envId: String): ContainerRuntimeStatus = ContainerRuntimeStatus.NotInstalled
            override fun containerPath(envId: String): String = ""
        }
        val repo = FakeContainerRepository().apply {
            containers.value = listOf(env("a"))
            createError = IOException("create boom")
            deleteError = IOException("delete boom")
        }
        val fileRepo = FakeContainerFileRepository().apply {
            statsResults["a"] = ContainerStats(5, 500L)
            capabilityResult = ContainerCapability(abi = "arm64-v8a", ripgrep = true, toybox = true, supportsContainer = true)
        }
        val vm = ContainerViewModel(repo, fileRepo, failingContainerRuntime, nodesController)
        subscribe(vm)
        val notices = mutableListOf<AppSnackbarNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.events.collect { notices += it } }

        assertTrue(vm.uiState.value.supportsContainer)
        assertEquals(ContainerStats(5, 500L), vm.uiState.value.summaries.single().stats)

        // create / delete 失败收容并弹 Error Snackbar（在支持容器的节点上）
        vm.onCreateClick()
        vm.onCreateNameChange("new-env")
        vm.onCreateConfirm()
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertTrue(notices.last().message.contains("create boom"))

        vm.onDeleteRequest(vm.uiState.value.summaries.single())
        vm.onDeleteConfirm()
        assertEquals(AppSnackbarType.Error, notices.last().type)
        assertTrue(notices.last().message.contains("delete boom"))

        // CONNECTING 阶段（空能力集 Fail-Closed）清空缓存且不得提前拉取旧节点列表或新节点能力
        val capsBeforeSwitch = fileRepo.capabilitiesCalls
        activeState.value = ActiveServerState(activeNodeId = "remote-1", status = ActiveServerStatus.CONNECTING)
        assertFalse(vm.uiState.value.supportsContainer)
        assertTrue(vm.uiState.value.summaries.isEmpty(), "CONNECTING 空能力过渡态应对 linux_container Fail-Closed 清空容器列表")
        assertEquals(capsBeforeSwitch, fileRepo.capabilitiesCalls, "CONNECTING 过渡态不得抢跑拉取能力")

        // 切到远端节点 CONNECTED（含 linux_container 但底层 supportsContainer=false）后应刷新能力与统计，且禁止弹出创建容器弹窗
        fileRepo.statsResults["a-remote"] = ContainerStats(9, 900L)
        fileRepo.capabilityResult = ContainerCapability(abi = "x86_64", ripgrep = true, toybox = false, supportsContainer = false)
        activeState.value = ActiveServerState(
            activeNodeId = "remote-1",
            status = ActiveServerStatus.CONNECTED,
            capabilities = setOf("core.chat", "workspace", "linux_container"),
        )
        repo.containers.value = listOf(env("a-remote"))
        assertFalse(vm.uiState.value.supportsContainer, "切节点后 supportsContainer 必须刷新")
        assertEquals(ContainerStats(9, 900L), vm.uiState.value.summaries.single().stats, "切节点后 statsCache 必须重置并重拉")
        vm.onCreateClick()
        assertFalse(vm.uiState.value.showCreateDialog, "supportsContainer=false 节点禁止弹窗创建容器")
    }

    @Test
    fun `反例：切节点时旧节点在途与迟到stats绝不能污染新节点statsCache或误删新节点requested`() = runTest {
        val activeState = MutableStateFlow(
            ActiveServerState(
                activeNodeId = "node-1",
                status = ActiveServerStatus.CONNECTED,
                capabilities = setOf("core.chat", "workspace", "linux_container"),
            ),
        )
        val nodesController = object : ServerNodesController {
            override val nodes = MutableStateFlow<List<RemoteServerNode>>(emptyList())
            override val activeState = activeState
            override suspend fun probe(draft: RemoteServerNodeDraft): Result<RemoteProbeSummary> = Result.failure(UnsupportedOperationException())
            override suspend fun saveNode(draft: RemoteServerNodeDraft): Result<RemoteServerNode> = Result.failure(UnsupportedOperationException())
            override suspend fun deleteNode(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun switchToLocal(): Result<ActiveServerState> = Result.success(activeState.value)
            override suspend fun switchToNode(id: String): Result<ActiveServerState> = Result.success(activeState.value)
        }
        val node1Gate = CompletableDeferred<ContainerStats>()
        val node2Gate = CompletableDeferred<ContainerStats>()
        var statsInvocations = 0
        val repo = FakeContainerRepository().apply { containers.value = listOf(env("shared")) }
        val fileRepo = FakeContainerFileRepository().apply {
            onStats = {
                statsInvocations++
                if (statsInvocations == 1) {
                    // 模拟旧节点 stats 不可取消迟到返回（或被取消时晚到）
                    withContext(NonCancellable) { node1Gate.await() }
                } else {
                    node2Gate.await()
                }
            }
        }
        val vm = ContainerViewModel(repo, fileRepo, serverNodes = nodesController)
        subscribe(vm)
        assertEquals(1, statsInvocations)

        // 切到 node-2 并发射同名 env("shared")：node-2 发起第 2 次 stats 请求
        activeState.value = ActiveServerState(
            activeNodeId = "node-2",
            status = ActiveServerStatus.CONNECTED,
            capabilities = setOf("core.chat", "workspace", "linux_container"),
        )
        repo.containers.value = emptyList()
        repo.containers.value = listOf(env("shared"))
        assertEquals(2, statsInvocations)

        // 放行 node-1 迟到的污染数据：必须被 nodeGeneration 丢弃，绝不写进 node-2 且绝不删掉 node-2 的 requested
        node1Gate.complete(ContainerStats(99, 9999L))
        assertFalse(vm.uiState.value.summaries.single().statsLoaded, "node-1 迟到统计绝不能污染 node-2")

        // 再发射包含同一 env("shared") 的列表：node-2 的 requested 仍在，不会触发第 3 次重复请求
        repo.containers.value = listOf(env("shared"), env("other"))
        assertEquals(3, statsInvocations, "仅新增的 other 触发一次，shared 的 requested 未被旧协程破坏")

        // 放行 node-2 的真实统计
        node2Gate.complete(ContainerStats(7, 700L))
        val sharedSummary = vm.uiState.value.summaries.first { it.container.id == "shared" }
        assertTrue(sharedSummary.statsLoaded)
        assertEquals(ContainerStats(7, 700L), sharedSummary.stats)
    }

    @Test
    fun `BackendRouter真实发射顺序：containers先于CONNECTED发射或CONNECTING转CONNECTED不重发列表时仍必须拉取统计`() = runTest {
        val activeState = MutableStateFlow(ActiveServerState(activeNodeId = "local", status = ActiveServerStatus.LOCAL))
        val nodesController = object : ServerNodesController {
            override val nodes = MutableStateFlow<List<RemoteServerNode>>(emptyList())
            override val activeState = activeState
            override suspend fun probe(draft: RemoteServerNodeDraft): Result<RemoteProbeSummary> = Result.failure(UnsupportedOperationException())
            override suspend fun saveNode(draft: RemoteServerNodeDraft): Result<RemoteServerNode> = Result.failure(UnsupportedOperationException())
            override suspend fun deleteNode(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun switchToLocal(): Result<ActiveServerState> = Result.success(activeState.value)
            override suspend fun switchToNode(id: String): Result<ActiveServerState> = Result.success(activeState.value)
        }
        val repo = FakeContainerRepository().apply { containers.value = listOf(env("local-env")) }
        val fileRepo = FakeContainerFileRepository().apply {
            statsResults["local-env"] = ContainerStats(1, 100L)
            statsResults["remote-env"] = ContainerStats(4, 400L)
            statsResults["primed-env"] = ContainerStats(8, 800L)
        }
        val vm = ContainerViewModel(repo, fileRepo, serverNodes = nodesController)
        subscribe(vm)
        assertEquals(ContainerStats(1, 100L), vm.uiState.value.summaries.single().stats)

        // 1) 模拟 BackendRouter.commitConnectedClient：_activeRemote(containers) 先于 _state(CONNECTED) 发射
        repo.containers.value = listOf(env("remote-env"))
        activeState.value = ActiveServerState(
            activeNodeId = "remote-1",
            status = ActiveServerStatus.CONNECTED,
            capabilities = setOf("core.chat", "workspace", "linux_container"),
        )
        val remoteSummary = vm.uiState.value.summaries.single()
        assertTrue(remoteSummary.statsLoaded, "containers 先于 activeState 发射时，切换后绝不能卡死在统计中")
        assertEquals(ContainerStats(4, 400L), remoteSummary.stats)

        // 2) 模拟冷启 primeRemoteFromCache -> reconnectPrimedRemote：CONNECTING 期间缓存带 linux_container 已有列表，转 CONNECTED 不重发 containers
        repo.containers.value = listOf(env("primed-env"))
        activeState.value = ActiveServerState(
            activeNodeId = "remote-2",
            status = ActiveServerStatus.CONNECTING,
            capabilities = setOf("core.chat", "workspace", "linux_container"),
        )
        assertFalse(vm.uiState.value.summaries.single().statsLoaded, "CONNECTING 期间应保持未加载")
        activeState.value = ActiveServerState(
            activeNodeId = "remote-2",
            status = ActiveServerStatus.CONNECTED,
            capabilities = setOf("core.chat", "workspace", "linux_container"),
        )
        val primedSummary = vm.uiState.value.summaries.single()
        assertTrue(primedSummary.statsLoaded, "CONNECTING->CONNECTED 不重发 containers 时也必须重新订阅并拉取统计")
        assertEquals(ContainerStats(8, 800L), primedSummary.stats)
    }

    @Test
    fun `无 linux_container 能力节点禁建容器且不拉取能力与列表`() = runTest {
        val activeState = MutableStateFlow(
            ActiveServerState(
                activeNodeId = "pc-node",
                status = ActiveServerStatus.CONNECTED,
                capabilities = setOf("core.chat", "workspace"),
            ),
        )
        val nodesController = object : ServerNodesController {
            override val nodes = MutableStateFlow<List<RemoteServerNode>>(emptyList())
            override val activeState = activeState
            override suspend fun probe(draft: RemoteServerNodeDraft): Result<RemoteProbeSummary> = Result.failure(UnsupportedOperationException())
            override suspend fun saveNode(draft: RemoteServerNodeDraft): Result<RemoteServerNode> = Result.failure(UnsupportedOperationException())
            override suspend fun deleteNode(id: String): Result<Unit> = Result.success(Unit)
            override suspend fun switchToLocal(): Result<ActiveServerState> = Result.success(activeState.value)
            override suspend fun switchToNode(id: String): Result<ActiveServerState> = Result.success(activeState.value)
        }
        val repo = FakeContainerRepository().apply { containers.value = listOf(env("stale")) }
        val fileRepo = FakeContainerFileRepository().apply {
            capabilityResult = ContainerCapability(abi = "arm64-v8a", ripgrep = true, toybox = true, supportsContainer = true)
        }
        val vm = ContainerViewModel(repo, fileRepo, serverNodes = nodesController)
        subscribe(vm)

        assertFalse(vm.uiState.value.supportsContainer, "无 linux_container 能力时 supportsContainer 必须为 false")
        assertTrue(vm.uiState.value.loaded, "非容器节点必须直接进入已加载态不卡骨架")
        assertTrue(vm.uiState.value.summaries.isEmpty(), "非容器节点列表应置空")
        assertEquals(0, fileRepo.capabilitiesCalls, "无 linux_container 能力时跳过 capabilities 探测")

        vm.onCreateClick()
        assertFalse(vm.uiState.value.showCreateDialog, "非容器节点禁止弹出创建容器弹窗")

        // 切到具备 linux_container 能力的节点后恢复容器列表与创建能力
        activeState.value = ActiveServerState(
            activeNodeId = "android-node",
            status = ActiveServerStatus.CONNECTED,
            capabilities = setOf("core.chat", "workspace", "linux_container"),
        )
        assertTrue(vm.uiState.value.supportsContainer)
        assertEquals(1, fileRepo.capabilitiesCalls)
        assertEquals(listOf("stale"), vm.uiState.value.summaries.map { it.container.id })

        vm.onCreateClick()
        assertTrue(vm.uiState.value.showCreateDialog)
    }
}
