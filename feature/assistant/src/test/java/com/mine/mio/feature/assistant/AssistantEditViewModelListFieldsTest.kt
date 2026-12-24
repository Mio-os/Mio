package com.mine.mio.feature.assistant

import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.RemoteProbeSummary
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.Provider
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// AssistantEditViewModel 列表型字段契约单测（纯 JVM）：备用开场白增删改（cardTags/groupOnlyGreetings 已随卡字段退役）。
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantEditViewModelListFieldsTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ---- fakes：只实现被调成员，其余 TODO()；upsert 语义对齐真仓库（落库后流自动刷新）----

    private class FakeAssistantRepository : AssistantRepository {
        val stored = mutableMapOf<String, Assistant>()
        override val assistants = MutableStateFlow<List<Assistant>>(emptyList())
        val upserts = mutableListOf<Assistant>()
        val inFlight = AtomicInteger(0)
        var maxConcurrent = 0
        var firstUpsertGate: CompletableDeferred<Unit>? = null
        var getByIdGate: CompletableDeferred<Unit>? = null
        override suspend fun getById(id: String): Assistant? {
            val snapshot = stored[id]
            val gate = getByIdGate
            if (gate != null) {
                getByIdGate = null
                gate.await()
            }
            return snapshot
        }
        override suspend fun upsert(assistant: Assistant) {
            val active = inFlight.incrementAndGet()
            if (active > maxConcurrent) maxConcurrent = active
            try {
                val gate = firstUpsertGate
                if (gate != null && upserts.isEmpty()) {
                    firstUpsertGate = null
                    gate.await()
                }
                upserts += assistant
                stored[assistant.id] = assistant
                assistants.value = stored.values.toList()
            } finally {
                inFlight.decrementAndGet()
            }
        }
        override fun assistantsSnapshot(): List<Assistant> { TODO() }
        override suspend fun assistantsNow(): List<Assistant> { TODO() }
        override suspend fun delete(id: String) { TODO() }
        override suspend fun copy(id: String): Assistant? = TODO()
    }

    private class FakeModelRepository : ModelRepository {
        override val models = MutableStateFlow<List<ModelInfo>>(emptyList())
        override fun modelsSnapshot(): List<ModelInfo> { TODO() }
        override suspend fun getById(id: String): ModelInfo? = TODO()
        override suspend fun getByProvider(providerId: String): List<ModelInfo> = TODO()
        override suspend fun upsert(model: ModelInfo) { TODO() }
        override suspend fun delete(id: String) { TODO() }
    }

    private class FakeProviderRepository : ProviderRepository {
        override val providers = MutableStateFlow<List<Provider>>(emptyList())
        override suspend fun getById(id: String): Provider? = TODO()
        override suspend fun upsert(provider: Provider) { TODO() }
        override suspend fun delete(id: String) { TODO() }
        override suspend fun reorder(orderedIds: List<String>) { TODO() }
    }

    private class FakeServerNodesController(initialNodeId: String) : ServerNodesController {
        override val nodes = MutableStateFlow<List<RemoteServerNode>>(emptyList())
        override val activeState = MutableStateFlow(ActiveServerState(activeNodeId = initialNodeId))
        override suspend fun probe(draft: RemoteServerNodeDraft): Result<RemoteProbeSummary> = TODO()
        override suspend fun saveNode(draft: RemoteServerNodeDraft): Result<RemoteServerNode> = TODO()
        override suspend fun deleteNode(id: String): Result<Unit> = TODO()
        override suspend fun switchToLocal(): Result<ActiveServerState> = TODO()
        override suspend fun switchToNode(id: String): Result<ActiveServerState> = TODO()
    }

    // 组 VM 并载入种子助手（Main 落 Unconfined → load 同步完成）。
    private fun loadedVm(seed: Assistant): Pair<AssistantEditViewModel, FakeAssistantRepository> {
        val repo = FakeAssistantRepository()
        val vm = AssistantEditViewModel(repo)
        repo.stored[seed.id] = seed
        vm.load(seed.id)
        return vm to repo
    }

    private fun assistant(
        id: String = "e1",
        alternateGreetings: List<String> = emptyList(),
    ) = Assistant(
        id = id,
        name = "名",
        avatar = "",
        alternateGreetings = alternateGreetings,
    )

    @Test
    fun `备用开场白追加空串按序号改写删除恰删指定条`() = runTest {
        val (vm, repo) = loadedVm(assistant(alternateGreetings = listOf("一", "二", "三")))
        vm.onAddAlternateGreeting()
        assertEquals(listOf("一", "二", "三", ""), vm.assistant.value?.alternateGreetings, "追加一条空卡片")
        vm.onAlternateGreetingChange(1, "贰")
        assertEquals(listOf("一", "贰", "三", ""), vm.assistant.value?.alternateGreetings, "按序号改单条")
        vm.onDeleteAlternateGreeting(0)
        assertEquals(listOf("贰", "三", ""), vm.assistant.value?.alternateGreetings, "恰删指定序号，其余保序")
        assertEquals(3, repo.upserts.size, "每次 setter 各一次 upsert")
        assertEquals(listOf("贰", "三", ""), repo.upserts.last().alternateGreetings, "落库即当前内存态")
    }

    @Test
    fun `备用开场白越界操作内容不变零落库`() = runTest {
        val (vm, repo) = loadedVm(assistant(alternateGreetings = listOf("一", "二")))
        vm.onAlternateGreetingChange(99, "X")
        vm.onDeleteAlternateGreeting(5)
        assertEquals(listOf("一", "二"), vm.assistant.value?.alternateGreetings, "越界下标不动内容（防御分支原样返回）")
        assertTrue(repo.upserts.isEmpty(), "相等早退：内容不变的无效编辑不进状态也不落库")
    }

    @Test
    fun `高频连续输入串行落库且最新值胜出不乱序覆盖`() = runTest {
        val (vm, repo) = loadedVm(assistant())
        val gate = CompletableDeferred<Unit>()
        repo.firstUpsertGate = gate

        vm.onNameChange("A")
        vm.onNameChange("AB")
        vm.onNameChange("ABC")
        assertEquals(1, repo.inFlight.get(), "首个 PUT 在途时不得并发启动第二个 PUT")

        gate.complete(Unit)

        assertEquals(1, repo.maxConcurrent, "Mutex 严格串行化所有 upsert")
        assertEquals(listOf("A", "ABC"), repo.upserts.map { it.name }, "中间态 AB 合并跳过，最终态 ABC 顺序落库")
        assertEquals("ABC", repo.stored["e1"]?.name)
    }

    @Test
    fun `在途未落库编辑或读取途中新编辑不得被load覆盖`() = runTest {
        // 场景 A：upsert 尚在途中，repo 仍为旧名；并发 load 不得用旧名覆盖本地编辑
        val upsertGate = CompletableDeferred<Unit>()
        val repoA = FakeAssistantRepository().apply {
            stored["e1"] = assistant().copy(name = "远端旧名")
            firstUpsertGate = upsertGate
        }
        val vmA = AssistantEditViewModel(repoA)
        vmA.seed(assistant().copy(name = "初始快照"))
        vmA.onNameChange("用户新名")
        assertEquals("远端旧名", repoA.stored["e1"]?.name, "确认此时尚未落库")

        vmA.load("e1")
        assertEquals("用户新名", vmA.assistant.value?.name, "在途编辑未落库期间 load 早退不覆盖")
        upsertGate.complete(Unit)
        assertEquals("用户新名", repoA.stored["e1"]?.name)

        // 场景 B：getById 挂起期间发生新编辑，即使该编辑先落库，迟到的旧快照也不得覆盖
        val readGate = CompletableDeferred<Unit>()
        val repoB = FakeAssistantRepository().apply {
            stored["e1"] = assistant().copy(name = "远端旧名")
            getByIdGate = readGate
        }
        val vmB = AssistantEditViewModel(repoB)
        vmB.seed(assistant().copy(name = "初始快照"))
        vmB.load("e1")
        vmB.onNameChange("途中新名")
        readGate.complete(Unit)

        assertEquals("途中新名", vmB.assistant.value?.name, "修订号已推进，迟到的 getById 旧快照必须丢弃")
    }

    @Test
    fun `落库完成后再次load可刷新子页写入的新备用开场白`() = runTest {
        val repo = FakeAssistantRepository().apply {
            stored["e1"] = assistant().copy(name = "初名")
        }
        val vm = AssistantEditViewModel(repo)
        vm.load("e1")
        vm.onNameChange("改后名")
        assertEquals("改后名", repo.stored["e1"]?.name)

        // 模拟子页 AssistantAltGreetingsScreen 往仓库写入新的 alternateGreetings
        repo.stored["e1"] = repo.stored.getValue("e1").copy(alternateGreetings = listOf("新开场白1", "新开场白2"))

        vm.load("e1")
        assertEquals(
            listOf("新开场白1", "新开场白2"),
            vm.assistant.value?.alternateGreetings,
            "落库完成后 load 必须刷新最新子页字段，避免后续编辑回写旧列表抹掉开场白",
        )
    }

    @Test
    fun `角色卡读取器遵守字节上限超限即拒`() {
        val okBytes = readBoundedBytes(ByteArrayInputStream(ByteArray(16)), maxBytes = 16)
        assertEquals(16, okBytes.size)
        assertThrows(IllegalArgumentException::class.java) {
            readBoundedBytes(ByteArrayInputStream(ByteArray(17)), maxBytes = 16)
        }
    }

    @Test
    fun `切节点中止刷盘后必须复位flushing切回原节点仍可正常落库`() = runTest {
        val repo = FakeAssistantRepository().apply {
            stored["e1"] = assistant().copy(name = "初名")
        }
        val nodes = FakeServerNodesController("node-a")
        val vm = AssistantEditViewModel(repo, serverNodes = nodes)
        vm.load("e1")

        // 切到远端节点 B 后触发编辑：不得写入节点 B，且 flushing 必须及时复位不得永久死锁
        nodes.activeState.value = ActiveServerState(activeNodeId = "node-b")
        vm.onNameChange("切走时编辑")
        assertTrue(repo.upserts.isEmpty(), "已切离绑定节点时不得向错误节点落库")

        // 切回原绑定节点 A 后继续编辑：必须能重新启动 flushPending 并成功落库
        nodes.activeState.value = ActiveServerState(activeNodeId = "node-a")
        vm.onNameChange("切回后编辑")
        assertEquals(listOf("切回后编辑"), repo.upserts.map { it.name }, "切回绑定节点后后续编辑须正常落库")
        assertEquals("切回后编辑", repo.stored["e1"]?.name)
    }
}
