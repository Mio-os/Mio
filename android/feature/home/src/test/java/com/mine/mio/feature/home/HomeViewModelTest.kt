package com.mine.mio.feature.home

import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ActiveServerStatus
import com.mine.mio.core.domain.remote.RemoteProbeSummary
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.core.domain.remote.RemoteServerNodeDraft
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.ClientActivityRepository
import com.mine.mio.core.domain.repository.UsageStatsRepository
import com.mine.mio.core.model.ClientActivityStats
import com.mine.mio.core.model.UsageMetrics
import com.mine.mio.core.model.UsageStats
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val loggedWarnings = mutableListOf<String>()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        loggedWarnings.clear()
        MineLog.install { level, tag, message, _ ->
            if (level == MineLog.Level.W) loggedWarnings += "$tag:$message"
        }
    }

    @AfterEach
    fun tearDown() {
        MineLog.reset()
        Dispatchers.resetMain()
    }

    private fun fakeServerNodes(initial: ActiveServerState = ActiveServerState()): ServerNodesController =
        object : ServerNodesController {
            override val nodes: StateFlow<List<RemoteServerNode>> = MutableStateFlow(emptyList())
            override val activeState: StateFlow<ActiveServerState> = MutableStateFlow(initial)
            override suspend fun probe(draft: RemoteServerNodeDraft): Result<RemoteProbeSummary> = error("unused")
            override suspend fun saveNode(draft: RemoteServerNodeDraft): Result<RemoteServerNode> = error("unused")
            override suspend fun deleteNode(id: String): Result<Unit> = error("unused")
            override suspend fun switchToLocal(): Result<ActiveServerState> = error("unused")
            override suspend fun switchToNode(id: String): Result<ActiveServerState> = error("unused")
        }

    @Test
    fun `用量与活跃流异常时记录MineLog并暴露错误态且不崩溃`() = runTest(dispatcher) {
        val usageRepo = object : UsageStatsRepository {
            override suspend fun load(): UsageStats = error("unused")
            override fun observe(): Flow<UsageStats> = flow { throw IOException("usage 500") }
        }
        val activityRepo = object : ClientActivityRepository {
            override val stats: Flow<ClientActivityStats> = flow { throw IOException("activity io") }
            override suspend fun recordLaunch() = Unit
            override suspend fun recordForegroundDay() = Unit
        }
        val vm = HomeViewModel(usageRepo, activityRepo, fakeServerNodes())
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isLoading, "用量流异常后必须退出加载态")
        assertNotNull(state.errorMessage, "必须向界面暴露可读错误态")
        assertTrue(state.errorMessage!!.contains("usage 500"))
        assertTrue(loggedWarnings.any { it.contains("加载主页用量统计失败") }, "必须经 MineLog.w 记录用量流失败")
        assertTrue(loggedWarnings.any { it.contains("加载客户端活跃统计失败") }, "必须经 MineLog.w 记录活跃流失败")
    }

    @Test
    fun `正常流推送更新统计与节点身份并清空错误`() = runTest(dispatcher) {
        val expectedStats = UsageStats(today = UsageMetrics(promptTokens = 1_200, requestCount = 3))
        val expectedActivity = ClientActivityStats(launchCount = 9, activeDays = 4)
        val usageRepo = object : UsageStatsRepository {
            override suspend fun load(): UsageStats = expectedStats
            override fun observe(): Flow<UsageStats> = flowOf(expectedStats)
        }
        val activityRepo = object : ClientActivityRepository {
            override val stats: Flow<ClientActivityStats> = flowOf(expectedActivity)
            override suspend fun recordLaunch() = Unit
            override suspend fun recordForegroundDay() = Unit
        }
        val remoteState = ActiveServerState(
            activeNodeId = "node-1",
            activeNodeName = "Linux 云端",
            status = ActiveServerStatus.CONNECTED,
            remoteOsName = "Linux",
        )
        val vm = HomeViewModel(usageRepo, activityRepo, fakeServerNodes(remoteState))
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertNull(state.errorMessage)
        assertEquals(1_200L, state.stats.today.promptTokens)
        assertEquals(9, state.clientActivity.launchCount)
        assertEquals("Linux 云端", state.activeNodeName)
        assertTrue(state.isRemoteNode)
    }
}
