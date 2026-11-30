package com.mine.mio.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.ClientActivityRepository
import com.mine.mio.core.domain.repository.UsageStatsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 主页 ViewModel：订阅当前节点持久账本统计、客户端启动活跃统计与节点切换状态。
class HomeViewModel(
    private val usageStatsRepository: UsageStatsRepository,
    private val clientActivityRepository: ClientActivityRepository,
    private val serverNodesController: ServerNodesController,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            usageStatsRepository.observe()
                .catch { _uiState.update { it.copy(isLoading = false) } }
                .collect { stats ->
                    _uiState.update { it.copy(isLoading = false, stats = stats) }
                }
        }
        viewModelScope.launch {
            clientActivityRepository.stats
                .catch { }
                .collect { activity ->
                    _uiState.update { it.copy(clientActivity = activity) }
                }
        }
        viewModelScope.launch {
            serverNodesController.activeState.collect { node ->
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
}
