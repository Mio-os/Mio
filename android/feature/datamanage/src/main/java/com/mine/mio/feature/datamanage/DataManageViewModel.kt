package com.mine.mio.feature.datamanage

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.DataBackupRepository
import com.mine.mio.core.model.DataBackupProgress
import com.mine.mio.core.model.DataBackupResult
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream

class DataManageViewModel(
    private val repository: DataBackupRepository,
    private val isLocalNode: () -> Boolean = { true },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DataManageUiState())
    val uiState: StateFlow<DataManageUiState> = _uiState.asStateFlow()

    // 仅 JVM 单测用：直置模式位，专测 dismissDialog 守卫。
    internal fun setModeForTest(mode: DataManageMode) {
        _uiState.update { it.copy(mode = mode) }
    }

    @Volatile
    private var operationJob: Job? = null
    private var refreshJob: Job? = null
    private var pickedImportUri: Uri? = null
    internal var pendingImportUriKey: String? = null
        private set

    init {
        refresh()
    }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            try {
                val estimate = repository.estimate()
                _uiState.update {
                    it.copy(
                        loading = false,
                        estimateBytes = estimate.totalBytes,
                        error = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "估算备份数据体积失败", e)
                _uiState.update {
                    it.copy(
                        loading = false,
                        error = e.message ?: "估算数据大小失败",
                    )
                }
            }
        }
    }

    fun onExportClick() {
        if (isOperationRunning()) return
        _uiState.update { it.copy(mode = DataManageMode.ExportConfirm, error = null) }
    }

    fun onImportClick() {
        if (isOperationRunning()) return
        _uiState.update { it.copy(error = null) }
    }

    fun dismissDialog() {
        if (_uiState.value.mode == DataManageMode.Progress) return
        clearPickedImport()
        _uiState.update { it.copy(mode = DataManageMode.Idle, inspection = null, error = null) }
    }

    fun export(uri: Uri, resolver: ContentResolver) {
        exportToStream { resolver.openOutputStream(uri) }
    }

    internal fun exportToStream(openOutput: () -> OutputStream?) {
        if (isOperationRunning()) {
            MineLog.w(TAG, "已有备份或恢复任务进行中，忽略重复导出请求")
            return
        }
        _uiState.update {
            it.copy(
                mode = DataManageMode.Progress,
                operation = DataManageOperation.Export,
                progress = null,
                error = null,
                exportedBytes = null,
            )
        }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]!!
            try {
                val result = try {
                    withContext(ioDispatcher) {
                        openOutput()?.use { output ->
                            repository.exportTo(output) { progress ->
                                if (operationJob === self) onProgress(progress)
                            }
                        } ?: DataBackupResult.Failed("无法创建备份文件")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "导出备份失败", e)
                    DataBackupResult.Failed(e.message ?: "导出失败")
                }
                if (operationJob !== self) return@launch
                when (result) {
                    is DataBackupResult.Exported -> _uiState.update {
                        it.copy(
                            mode = DataManageMode.Idle,
                            operation = DataManageOperation.None,
                            progress = null,
                            exportedBytes = result.bytes,
                        )
                    }

                    is DataBackupResult.Failed -> failMessage(result.message, mode = DataManageMode.Idle)

                    is DataBackupResult.NeedsRestart -> {
                        MineLog.w(TAG, "导出返回意外的 NeedsRestart 结果: ${result.message}")
                        failMessage(
                            result.message?.takeIf { it.isNotBlank() } ?: "导出返回了意外状态，请重试",
                            mode = DataManageMode.Idle,
                        )
                    }
                }
            } catch (e: CancellationException) {
                if (operationJob === self) resetProgressIfActive()
                throw e
            } finally {
                if (operationJob === self) operationJob = null
            }
        }
        operationJob = job
        job.start()
    }

    fun onImportPicked(uri: Uri, resolver: ContentResolver) {
        if (isOperationRunning()) {
            MineLog.w(TAG, "已有备份或恢复任务进行中，忽略重复导入解析请求")
            return
        }
        pickedImportUri = uri
        onImportPickedStream(uri.toString()) { resolver.openInputStream(uri) }
    }

    internal fun onImportPickedStream(uriKey: String, openInput: () -> InputStream?) {
        if (isOperationRunning()) {
            MineLog.w(TAG, "已有备份或恢复任务进行中，忽略重复导入解析请求")
            return
        }
        pendingImportUriKey = uriKey
        _uiState.update {
            it.copy(
                mode = DataManageMode.Progress,
                operation = DataManageOperation.Import,
                progress = null,
                error = null,
            )
        }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]!!
            try {
                val inspection = withContext(ioDispatcher) {
                    openInput()?.use { repository.inspect(it) }
                        ?: error("无法打开备份文件")
                }
                if (operationJob !== self) return@launch
                _uiState.update {
                    it.copy(
                        mode = DataManageMode.ImportPreview,
                        operation = DataManageOperation.None,
                        progress = null,
                        inspection = inspection,
                    )
                }
            } catch (e: CancellationException) {
                if (operationJob === self) {
                    clearPickedImport()
                    resetProgressIfActive()
                }
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "解析导入备份失败", e)
                if (operationJob === self) {
                    clearPickedImport()
                    failMessage(e.message ?: "无法读取备份", mode = DataManageMode.Idle)
                }
            } finally {
                if (operationJob === self) operationJob = null
            }
        }
        operationJob = job
        job.start()
    }

    fun confirmImport(resolver: ContentResolver) {
        val uri = pickedImportUri
        if (uri == null) {
            MineLog.w(TAG, "确认导入时缺少已选备份文件")
            failMessage("未找到已选备份文件，请重新选择", mode = DataManageMode.Idle)
            return
        }
        confirmImport(uri, resolver)
    }

    fun confirmImport(uri: Uri, resolver: ContentResolver) {
        if (isOperationRunning()) {
            MineLog.w(TAG, "已有备份或恢复任务进行中，忽略重复导入确认请求")
            return
        }
        pickedImportUri = uri
        pendingImportUriKey = uri.toString()
        confirmImportStream { resolver.openInputStream(uri) }
    }

    internal fun confirmPickedImportStream(openInput: (String) -> InputStream?) {
        val uriKey = pendingImportUriKey
        if (uriKey == null) {
            MineLog.w(TAG, "确认导入时缺少已选备份文件标识")
            failMessage("未找到已选备份文件，请重新选择", mode = DataManageMode.Idle)
            return
        }
        confirmImportStream { openInput(uriKey) }
    }

    internal fun confirmImportStream(openInput: () -> InputStream?) {
        if (isOperationRunning()) {
            MineLog.w(TAG, "已有备份或恢复任务进行中，忽略重复导入确认请求")
            return
        }
        _uiState.update {
            it.copy(
                mode = DataManageMode.Progress,
                operation = DataManageOperation.Import,
                progress = null,
                error = null,
            )
        }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]!!
            try {
                val result = try {
                    withContext(ioDispatcher) {
                        openInput()?.use { input ->
                            repository.importFrom(input) { progress ->
                                if (operationJob === self) onProgress(progress)
                            }
                        } ?: error("无法打开备份文件")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(TAG, "恢复备份失败", e)
                    DataBackupResult.Failed(e.message ?: "恢复失败")
                }
                if (operationJob !== self) return@launch
                when (result) {
                    is DataBackupResult.NeedsRestart -> {
                        clearPickedImport()
                        val local = isLocalNode()
                        _uiState.update {
                            it.copy(
                                mode = DataManageMode.Restart,
                                operation = DataManageOperation.None,
                                progress = null,
                                inspection = null,
                                canRestartLocalApp = local,
                                restartMessage = if (local) {
                                    result.message
                                } else {
                                    result.message?.takeIf { msg -> msg.isNotBlank() }
                                        ?: "远端节点已完成备份暂存，请在服务端重启 Mio 服务以完成恢复（无需重启本机应用）。"
                                },
                            )
                        }
                    }

                    is DataBackupResult.Failed -> {
                        clearPickedImport()
                        failMessage(result.message, mode = DataManageMode.Idle)
                    }

                    is DataBackupResult.Exported -> {
                        MineLog.w(TAG, "恢复返回意外的 Exported 结果: bytes=${result.bytes}")
                        clearPickedImport()
                        failMessage("恢复返回了意外状态，请重试", mode = DataManageMode.Idle)
                    }
                }
            } catch (e: CancellationException) {
                if (operationJob === self) resetProgressIfActive()
                throw e
            } finally {
                if (operationJob === self) operationJob = null
            }
        }
        operationJob = job
        job.start()
    }

    fun cancelOperation() {
        repository.cancel()
        operationJob?.cancel()
        operationJob = null
        clearPickedImport()
        _uiState.update {
            it.copy(
                mode = DataManageMode.Idle,
                operation = DataManageOperation.None,
                progress = null,
                inspection = null,
            )
        }
    }

    fun consumeExportedBytes() {
        _uiState.update { it.copy(exportedBytes = null) }
    }

    fun consumeError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun isOperationRunning(): Boolean = operationJob?.isActive == true

    private fun clearPickedImport() {
        pickedImportUri = null
        pendingImportUriKey = null
    }

    private fun resetProgressIfActive() {
        _uiState.update { state ->
            if (state.mode == DataManageMode.Progress) {
                state.copy(
                    mode = DataManageMode.Idle,
                    operation = DataManageOperation.None,
                    progress = null,
                )
            } else {
                state
            }
        }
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

    private companion object {
        const val TAG = "DataManageVM"
    }
}