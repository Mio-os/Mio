package com.mine.minechat.feature.datamanage

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.DataBackupRepository
import com.mine.minechat.core.model.DataBackupProgress
import com.mine.minechat.core.model.DataBackupResult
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
) : ViewModel() {

    private val _uiState = MutableStateFlow(DataManageUiState())
    val uiState: StateFlow<DataManageUiState> = _uiState.asStateFlow()

    /** 仅 JVM 单测进场用：Progress/ImportPreview 等态只能经 SAF 门内方法（export/import 链）进入，
     *  纯测试无法驱动，直置模式位以专测 dismissDialog 守卫（2026-10-21 起替代测试反射，生产代码不调用）。 */
    internal fun setModeForTest(mode: DataManageMode) {
        _uiState.update { it.copy(mode = mode) }
    }

    private var operationJob: Job? = null
    private var pendingUri: Uri? = null
    private var pendingPassphrase: String? = null

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val estimate = runCatching { repository.estimate() }
            val report = runCatching { repository.lastRestoreReport() }
                .getOrNull()?.takeIf { it.status != "success" }
            _uiState.update {
                it.copy(
                    loading = false,
                    estimateBytes = estimate.getOrNull()?.totalBytes ?: it.estimateBytes,
                    lastReport = report,
                    error = estimate.exceptionOrNull()?.message,
                )
            }
        }
    }

    fun onExportClick() {
        _uiState.update { it.copy(mode = DataManageMode.ExportConfirm, error = null, message = null) }
    }

    fun onImportClick() {
        _uiState.update { it.copy(error = null, message = null) }
    }

    fun dismissDialog() {
        if (_uiState.value.mode == DataManageMode.Progress) return
        _uiState.update { it.copy(mode = DataManageMode.Idle, inspection = null, error = null, message = null) }
    }

    fun export(uri: Uri, resolver: ContentResolver, passphrase: String?, encryptRequested: Boolean = false) {
        if (encryptRequested && passphrase.isNullOrBlank()) {
            runCatching { resolver.delete(uri, null, null) }
            failMessage("导出已取消：口令状态丢失，请重新导出", mode = DataManageMode.Idle)
            return
        }
        pendingUri = uri
        pendingPassphrase = passphrase
        _uiState.update {
            it.copy(
                mode = DataManageMode.Progress,
                operation = DataManageOperation.Export,
                progress = null,
                error = null,
                message = null,
                exportedBytes = null,
            )
        }
        operationJob = viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    resolver.openOutputStream(uri)?.use { output ->
                        repository.exportTo(output, passphrase, ::onProgress)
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
        pendingUri = uri
        pendingPassphrase = null
        _uiState.update {
            it.copy(
                mode = DataManageMode.Progress,
                operation = DataManageOperation.Import,
                progress = null,
                error = null,
                message = null,
            )
        }
        operationJob = viewModelScope.launch {
            val peek = runCatching {
                withContext(Dispatchers.IO) {
                    resolver.openInputStream(uri)?.use { repository.peek(it) }
                        ?: error("无法打开备份文件")
                }
            }
            peek.fold(
                onSuccess = { info ->
                    if (info.encrypted) {
                        _uiState.update {
                            it.copy(mode = DataManageMode.ImportPassphrase, operation = DataManageOperation.None)
                        }
                    } else {
                        inspect(uri, resolver, null)
                    }
                },
                onFailure = {
                    if (it is CancellationException) throw it
                    fail(it, mode = DataManageMode.Idle)
                },
            )
        }
    }

    fun submitImportPassphrase(uri: Uri, resolver: ContentResolver, passphrase: String) {
        if (passphrase.isBlank()) {
            _uiState.update { it.copy(error = "口令不能为空") }
            return
        }
        pendingPassphrase = passphrase
        inspect(uri, resolver, passphrase)
    }

    fun confirmImport(uri: Uri, resolver: ContentResolver) {
        val passphrase = pendingPassphrase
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
                        repository.importFrom(input, passphrase, ::onProgress)
                    } ?: error("无法打开备份文件")
                }
            }.getOrElse {
                if (it is CancellationException) throw it
                DataBackupResult.Failed(it.message ?: "恢复失败")
            }
            when (result) {
                is DataBackupResult.NeedsRestart -> {
                    val report = runCatching { repository.lastRestoreReport() }
                        .getOrNull()
                        ?.takeIf { it.status != "success" }
                    _uiState.update {
                        it.copy(
                            mode = DataManageMode.Restart,
                            operation = DataManageOperation.None,
                            progress = null,
                            lastReport = report,
                            restartMessage = result.message,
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
                message = "已取消",
            )
        }
    }

    fun consumeMessage() {
        _uiState.update { it.copy(message = null, exportedBytes = null) }
    }

    fun consumeError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun inspect(uri: Uri, resolver: ContentResolver, passphrase: String?) {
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
                    resolver.openInputStream(uri)?.use { repository.inspect(it, passphrase) }
                        ?: error("无法打开备份文件")
                }
            }
            result.fold(
                onSuccess = { inspection ->
                    pendingPassphrase = passphrase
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
                    val message = error.message ?: "无法读取备份"
                    _uiState.update {
                        it.copy(
                            mode = if (passphrase != null && message.contains("口令")) {
                                DataManageMode.ImportPassphrase
                            } else {
                                DataManageMode.Idle
                            },
                            operation = DataManageOperation.None,
                            progress = null,
                            error = message,
                        )
                    }
                },
            )
        }
    }

    private fun fail(error: Throwable, mode: DataManageMode) {
        failMessage(error.message ?: "操作失败", mode)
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