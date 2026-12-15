package com.mine.mio.feature.datamanage

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.DataBackupRepository
import com.mine.mio.core.model.DataBackupProgress
import com.mine.mio.core.model.DataBackupResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DataManageViewModel(
    private val repository: DataBackupRepository,
    private val isLocalNode: () -> Boolean = { true },
) : ViewModel() {

    private val _uiState = MutableStateFlow(DataManageUiState())
    val uiState: StateFlow<DataManageUiState> = _uiState.asStateFlow()

    // 仅 JVM 单测用：直置模式位，专测 dismissDialog 守卫。
    internal fun setModeForTest(mode: DataManageMode) {
        _uiState.update { it.copy(mode = mode) }
    }

    private var operationJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val estimate = runCatching { repository.estimate() }
            _uiState.update {
                it.copy(
                    loading = false,
                    estimateBytes = estimate.getOrNull()?.totalBytes ?: it.estimateBytes,
                    error = estimate.exceptionOrNull()?.message,
                )
            }
        }
    }

    fun onExportClick() {
        _uiState.update { it.copy(mode = DataManageMode.ExportConfirm, error = null) }
    }

    fun onImportClick() {
        _uiState.update { it.copy(error = null) }
    }

    fun dismissDialog() {
        if (_uiState.value.mode == DataManageMode.Progress) return
        _uiState.update { it.copy(mode = DataManageMode.Idle, inspection = null, error = null) }
    }

    fun export(uri: Uri, resolver: ContentResolver) {
        _uiState.update {
            it.copy(
                mode = DataManageMode.Progress,
                operation = DataManageOperation.Export,
                progress = null,
                error = null,
                exportedBytes = null,
            )
        }
        operationJob = viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    resolver.openOutputStream(uri)?.use { output ->
                        repository.exportTo(output, ::onProgress)
                    } ?: DataBackupResult.Failed("无法创建备份文件")
                }
            }.getOrElse {
                if (it is CancellationException) throw it
                DataBackupResult.Failed(it.message ?: "导出失败")
            }
            when (result) {
                is DataBackupResult.Exported -> _uiState.update {
                    it.copy(
                        mode = DataManageMode.Idle,
                        operation = DataManageOperation.None,
                        progress = null,
                        exportedBytes = result.bytes,
                    )
                }

                is DataBackupResult.Failed -> _uiState.update {
                    it.copy(
                        mode = DataManageMode.Idle,
                        operation = DataManageOperation.None,
                        progress = null,
                        error = result.message,
                    )
                }

                is DataBackupResult.NeedsRestart -> Unit
            }
        }
    }

    fun onImportPicked(uri: Uri, resolver: ContentResolver) {
        _uiState.update {
            it.copy(
                mode = DataManageMode.Progress,
                operation = DataManageOperation.Import,
                progress = null,
                error = null,
            )
        }
        operationJob = viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    resolver.openInputStream(uri)?.use { repository.inspect(it) }
                        ?: error("无法打开备份文件")
                }
            }
            result.fold(
                onSuccess = { inspection ->
                    _uiState.update {
                        it.copy(
                            mode = DataManageMode.ImportPreview,
                            operation = DataManageOperation.None,
                            inspection = inspection,
                        )
                    }
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    failMessage(error.message ?: "无法读取备份", mode = DataManageMode.Idle)
                },
            )
        }
    }

    fun confirmImport(uri: Uri, resolver: ContentResolver) {
        _uiState.update {
            it.copy(
                mode = DataManageMode.Progress,
                operation = DataManageOperation.Import,
                progress = null,
                error = null,
            )
        }
        operationJob = viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    resolver.openInputStream(uri)?.use { input ->
                        repository.importFrom(input, ::onProgress)
                    } ?: error("无法打开备份文件")
                }
            }.getOrElse {
                if (it is CancellationException) throw it
                DataBackupResult.Failed(it.message ?: "恢复失败")
            }
            when (result) {
                is DataBackupResult.NeedsRestart -> {
                    val local = isLocalNode()
                    _uiState.update {
                        it.copy(
                            mode = DataManageMode.Restart,
                            operation = DataManageOperation.None,
                            progress = null,
                            canRestartLocalApp = local,
                            restartMessage = if (local) {
                                result.message
                            } else {
                                result.message?.takeIf { it.isNotBlank() }
                                    ?: "远端节点已完成备份暂存，请在服务端重启 Mio 服务以完成恢复（无需重启本机应用）。"
                            },
                        )
                    }
                }

                is DataBackupResult.Failed -> failMessage(result.message, mode = DataManageMode.Idle)
                is DataBackupResult.Exported -> Unit
            }
        }
    }

    fun cancelOperation() {
        repository.cancel()
        operationJob?.cancel()
        operationJob = null
        _uiState.update {
            it.copy(
                mode = DataManageMode.Idle,
                operation = DataManageOperation.None,
                progress = null,
            )
        }
    }

    fun consumeExportedBytes() {
        _uiState.update { it.copy(exportedBytes = null) }
    }

    fun consumeError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun failMessage(message: String, mode: DataManageMode) {
        _uiState.update {
            it.copy(
                mode = mode,
                operation = DataManageOperation.None,
                progress = null,
                error = message,
            )
        }
    }

    private fun onProgress(progress: DataBackupProgress) {
        _uiState.update { it.copy(progress = progress) }
    }
}