package com.mine.minechat.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.UsageStatsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 主页 ViewModel：持有 [HomeUiState]，进页时**一次性**拉取用量统计快照。
 *
 * 取 one-shot 而非 Room `Flow`：流式生成期间每个 chunk 都更新 `message` 行 ⇒ 失效通知会让全表
 * SUM 反复重算；而主页每次进入都是新 nav entry、VM 重建即重拉，够新鲜（模式对齐
 * `AssistantUsageViewModel`）。已知边界：停在主页期间后台流式继续，数字不实时刷新。
 */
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