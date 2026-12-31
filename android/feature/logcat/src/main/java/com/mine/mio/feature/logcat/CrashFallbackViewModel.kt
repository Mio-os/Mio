package com.mine.mio.feature.logcat

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.log.MineLog
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 崩溃兜底调试页 VM：读留档列表/堆栈、常开日志开关（SettingsRepository 落盘）、删除留档、SAF 导出
class CrashFallbackViewModel(
    private val store: CrashReportStore,
    private val settings: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CrashFallbackUiState())
    val uiState: StateFlow<CrashFallbackUiState> = _uiState.asStateFlow()

    init {
        reload()
        viewModelScope.launch {
            settings.crashAutoLogEnabled
                .catch { e ->
                    MineLog.w(TAG, "observe crashAutoLogEnabled failed", e)
                }
                .collect { enabled ->
                    _uiState.update { it.copy(autoLogEnabled = enabled) }
                }
        }
    }

    fun onAutoLogToggle(enabled: Boolean) {
        viewModelScope.launch {
            try {
                settings.setCrashAutoLogEnabled(enabled)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "setCrashAutoLogEnabled failed: enabled=$enabled", e)
            }
        }
    }

    fun onDeleteReport(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                store.deleteReport(id)
                reloadInternal()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "delete crash report failed: id=$id", e)
            }
        }
    }

    // 解析导出目标文件（null = 文件不存在，Screen 不发起 SAF）
    fun fileFor(id: String, kind: CrashExportKind): File? = when (kind) {
        CrashExportKind.Stack -> store.stackFile(id)
        CrashExportKind.SessionLog -> store.sessionLogFile(id)
        CrashExportKind.DumpLog -> store.dumpLogFile(id)
    }

    // SAF 回调透传：导出写结果经 onResult 回吐给 Screen 弹提示条
    fun onExportUriReceived(uri: Uri, file: File, onResult: (Boolean) -> Unit = {}) =
        store.exportTo(file, uri, onResult)

    private fun reload() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                reloadInternal()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "reload crash reports failed", e)
            }
        }
    }

    private fun reloadInternal() {
        val reports = store.listReports()
        val latest = reports.firstOrNull()?.let { store.readStack(it.id) }
        _uiState.update { it.copy(reports = reports, latestStack = latest) }
    }

    private companion object {
        const val TAG = "CrashFallbackViewModel"
    }
}
