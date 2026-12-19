package com.mine.mio.feature.netcapture

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.NetworkLogRepository
import com.mine.mio.core.model.NetworkLogEntry
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 网络抓包页 ViewModel：只读展示 core:network 采集的请求列表（环形缓冲 50 条）+ 清空
class NetworkCaptureViewModel(
    private val networkLogRepo: NetworkLogRepository,
) : ViewModel() {

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    val entries: StateFlow<List<NetworkLogEntry>> = networkLogRepo.entries
        .catch { e ->
            MineLog.w(TAG, "observe network log entries failed", e)
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun onClearClick() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                networkLogRepo.clear()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "clear network logs failed", e)
                val detail = e.message?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
                _errors.tryEmit(detail.ifEmpty { "清空抓包记录失败" })
            }
        }
    }

    private companion object {
        const val TAG = "NetworkCaptureViewModel"
    }
}
