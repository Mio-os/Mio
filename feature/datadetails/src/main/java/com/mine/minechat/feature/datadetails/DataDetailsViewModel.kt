package com.mine.minechat.feature.datadetails

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.StorageStatsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 数据详情主页 VM：进入页面时一次性计算占用，之后保持静态（下次进入重算）。 */
class DataDetailsViewModel(
    private val storageRepo: StorageStatsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DataDetailsUiState())
    val uiState: StateFlow<DataDetailsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            _uiState.value = DataDetailsUiState(loading = false, stats = storageRepo.computeStats())
        }
    }
}