package com.mine.mio.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.ClientActivityRepository
import com.mine.mio.core.domain.repository.UsageStatsRepository
import com.mine.mio.core.model.UsageStats
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 主页 ViewModel：订阅当前节点持久账本统计、客户端启动活跃统计与节点切换状态。
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val usageStatsRepository: UsageStatsRepository,
    private val clientActivityRepository: ClientActivityRepository,
    private val serverNodesController: ServerNodesController,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            serverNodesController.activeState
                .map { it.activeNodeId }
                .distinctUntilChanged()
                .flatMapLatest {
                    usageStatsRepository.observe()
                        .onStart {
                            _uiState.update {
                                it.copy(
                                    stats = UsageStats(),
                                    isLoading = true,
                                    errorMessage = null,
                                )
                            }
                        }
                        .catch { e ->
                            MineLog.w(TAG, "加载主页用量统计失败", e)
                            _uiState.update {
                                it.copy(
                                    isLoading = false,
                                    errorMessage = formatError("加载用量统计失败", e),
                                )
                            }
                        }
                }
                .collect { stats ->
                    _uiState.update { it.copy(isLoading = false, stats = stats, errorMessage = null) }
                }
        }
        viewModelScope.launch {
            clientActivityRepository.stats
                .catch { e ->
                    MineLog.w(TAG, "加载客户端活跃统计失败", e)
                    _uiState.update {
                        it.copy(
                            errorMessage = it.errorMessage ?: formatError("加载活跃统计失败", e),
                        )
                    }
                }
                .collect { activity ->
                    _uiState.update { it.copy(clientActivity = activity) }
                }
        }
        viewModelScope.launch {
            serverNodesController.activeState
                .collect { node ->
                    _uiState.update {
                        it.copy(
                            activeNodeName = node.activeNodeName.ifBlank { "本机" },
                            isRemoteNode = node.isRemote,
                            remoteOsName = node.remoteOsName,
                        )
                    }
                }
        }
    }

    fun onRangeSelect(range: HomeRange) {
        _uiState.update { it.copy(range = range) }
    }

    fun onTrendMetricSelect(metric: HomeTrendMetric) {
        _uiState.update { it.copy(trendMetric = metric) }
    }

    fun onTrendWindowSelect(window: HomeTrendWindow) {
        _uiState.update { it.copy(trendWindow = window) }
    }

    fun onBreakdownTabSelect(tab: HomeBreakdownTab) {
        _uiState.update { it.copy(breakdownTab = tab) }
    }

    private fun formatError(prefix: String, error: Throwable): String {
        val detail = error.message?.trim().orEmpty()
        return if (detail.isEmpty()) "$prefix，请稍后重试" else "$prefix：$detail"
    }

    private companion object {
        const val TAG = "HomeVM"
    }
}
