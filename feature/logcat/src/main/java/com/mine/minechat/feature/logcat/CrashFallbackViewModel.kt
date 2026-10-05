package com.mine.minechat.feature.logcat

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * 崩溃兜底调试页 VM：读留档列表/堆栈（IO 线程）、常开日志开关（SettingsRepository 落盘，
 * 开启后 MineChatApp 下次启动自动 start LogcatRecorder）、删除留档、SAF 导出。
 */
class CrashFallbackViewModel(
    private val store: CrashReportStore,
    private val settings: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CrashFallbackUiState())
    val uiState: StateFlow<CrashFallbackUiState> = _uiState.asStateFlow()

    init {
        reload()
        viewModelScope.launch {
            settings.crashAutoLogEnabled.collect { enabled ->
                _uiState.update { it.copy(autoLogEnabled = enabled) }
            }
        }
    }

    fun onAutoLogToggle(enabled: Boolean) {
        viewModelScope.launch { settings.setCrashAutoLogEnabled(enabled) }
    }

    fun onDeleteReport(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            store.deleteReport(id)
            reloadInternal()
        }
    }

    /** 解析导出目标文件（null = 文件不存在，Screen 不发起 SAF）。 */
    fun fileFor(id: String, kind: CrashExportKind): File? = when (kind) {
        CrashExportKind.Stack -> store.stackFile(id)
        CrashExportKind.SessionLog -> store.sessionLogFile(id)
        CrashExportKind.DumpLog -> store.dumpLogFile(id)
    }

    /** SAF 回调透传：导出写结果经 onResult 回吐给 Screen 弹提示条（2026-10-02 回音统一）。 */
    fun onExportUriReceived(uri: Uri, file: File, onResult: (Boolean) -> Unit = {}) =
        store.exportTo(file, uri, onResult)

    private fun reload() {
        viewModelScope.launch(Dispatchers.IO) { reloadInternal() }
    }

    private fun reloadInternal() {
        val reports = store.listReports()
        val latest = reports.firstOrNull()?.let { store.readStack(it.id) }
        _uiState.update { it.copy(reports = reports, latestStack = latest) }
    }
}
