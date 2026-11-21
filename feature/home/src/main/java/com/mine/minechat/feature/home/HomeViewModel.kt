package com.mine.minechat.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.UsageStatsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 主页 ViewModel：进页一次性拉取用量统计快照填充 HomeUiState（one-shot，不订阅 Flow）
class HomeViewModel(
    private val usageStatsRepository: UsageStatsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val stats = usageStatsRepository.load()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    todayTokens = stats.todayTokens,
                    totalTokens = stats.totalTokens,
                    todayMessages = stats.todayMessages,
                    totalMessages = stats.totalMessages,
                )
            }
        }
    }
}