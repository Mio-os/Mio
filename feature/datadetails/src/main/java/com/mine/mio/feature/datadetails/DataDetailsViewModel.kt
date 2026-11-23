package com.mine.mio.feature.datadetails

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.StorageCleanerRepository
import com.mine.mio.core.domain.repository.StorageStatsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 数据详情 VM：实时订阅存储占用快照 + 手动孤儿残留扫描与确认清理。
class DataDetailsViewModel(
    private val storageRepo: StorageStatsRepository,
    private val cleanerRepo: StorageCleanerRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DataDetailsUiState())
    val uiState: StateFlow<DataDetailsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            storageRepo.observeStats().collect { stats ->
                _uiState.update { it.copy(loading = false, stats = stats) }
            }
        }
    }

    fun scanOrphans() {
        if (_uiState.value.scanning || _uiState.value.cleaning) return
        viewModelScope.launch {
            _uiState.update { it.copy(scanning = true, lastCleanResult = null) }
            val report = runCatching { cleanerRepo.scanOrphans() }.getOrNull()
            _uiState.update { it.copy(scanning = false, scanReport = report) }
        }
    }

    fun cleanOrphans() {
        if (_uiState.value.scanning || _uiState.value.cleaning) return
        viewModelScope.launch {
            _uiState.update { it.copy(cleaning = true) }
            val result = runCatching { cleanerRepo.cleanOrphans() }.getOrNull()
            val refreshed = runCatching { cleanerRepo.scanOrphans() }.getOrNull()
            _uiState.update {
                it.copy(
                    cleaning = false,
                    scanReport = refreshed,
                    lastCleanResult = result,
                )
            }
        }
    }
}
