package com.mine.mio.feature.datadetails

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.StorageCleanerRepository
import com.mine.mio.core.domain.repository.StorageStatsRepository
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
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
            storageRepo.observeStats()
                .catch { e ->
                    MineLog.w(TAG, "观察存储占用统计失败", e)
                    _uiState.update { it.copy(loading = false) }
                }
                .collect { stats ->
                    _uiState.update { it.copy(loading = false, stats = stats) }
                }
        }
    }

    fun scanOrphans() {
        if (_uiState.value.scanning || _uiState.value.cleaning) return
        _uiState.update { it.copy(scanning = true, cleanupError = null) }
        viewModelScope.launch {
            try {
                try {
                    val report = cleanerRepo.scanOrphans()
                    _uiState.update {
                        it.copy(scanReport = report, lastCleanResult = null, cleanupError = null)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "扫描孤儿残留失败", e)
                    _uiState.update {
                        it.copy(
                            lastCleanResult = null,
                            cleanupError = OrphanCleanupFailure(
                                isClean = false,
                                detail = e.message?.trim()?.takeIf(String::isNotEmpty),
                            ),
                        )
                    }
                }
            } finally {
                _uiState.update { it.copy(scanning = false) }
            }
        }
    }

    fun cleanOrphans() {
        if (_uiState.value.scanning || _uiState.value.cleaning) return
        _uiState.update { it.copy(cleaning = true, cleanupError = null) }
        viewModelScope.launch {
            try {
                val result = try {
                    cleanerRepo.cleanOrphans()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "清理孤儿残留失败", e)
                    _uiState.update {
                        it.copy(
                            lastCleanResult = null,
                            cleanupError = OrphanCleanupFailure(
                                isClean = true,
                                detail = e.message?.trim()?.takeIf(String::isNotEmpty),
                            ),
                        )
                    }
                    return@launch
                }
                val refreshed = try {
                    cleanerRepo.scanOrphans()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "清理后复扫孤儿残留失败", e)
                    null
                }
                _uiState.update {
                    it.copy(
                        scanReport = refreshed,
                        lastCleanResult = result,
                        cleanupError = null,
                    )
                }
            } finally {
                _uiState.update { it.copy(cleaning = false) }
            }
        }
    }

    private companion object {
        const val TAG = "DataDetailsViewModel"
    }
}
