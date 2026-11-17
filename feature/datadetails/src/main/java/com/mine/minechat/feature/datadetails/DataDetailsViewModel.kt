package com.mine.minechat.feature.datadetails

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.StorageStatsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// 数据详情在图库打开期间继续接收最新占用。
class DataDetailsViewModel(
    private val storageRepo: StorageStatsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DataDetailsUiState())
    val uiState: StateFlow<DataDetailsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            storageRepo.observeStats().collect { stats ->
                _uiState.value = DataDetailsUiState(loading = false, stats = stats)
            }
        }
    }
}