package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.model.WebSearchSettings
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class WebSearchListViewModel(private val repository: WebSearchSettingsRepository) : ViewModel() {
    val state: StateFlow<WebSearchSettings?> = repository.settings
        .catch { e ->
            MineLog.w(TAG, "读取联网搜索服务列表失败", e)
            emit(WebSearchSettings())
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    fun onRemove(id: String) {
        viewModelScope.launch {
            try {
                repository.remove(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "删除联网搜索服务失败: id=$id", e)
                val detail = e.message?.trim().orEmpty()
                val msg = if (detail.isNotEmpty()) "删除失败：$detail" else "删除搜索服务失败，请重试"
                _events.tryEmit(AppSnackbarNotice(msg, AppSnackbarType.Error))
            }
        }
    }

    private companion object {
        const val TAG = "WebSearchListViewModel"
    }
}
