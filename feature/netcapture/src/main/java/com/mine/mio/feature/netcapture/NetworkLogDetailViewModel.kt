package com.mine.mio.feature.netcapture

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.NetworkLogRepository
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn

// 请求详情页 VM：按 id 订阅抓包列表流（条目持续变化），被挤掉/清空即映射成空态
class NetworkLogDetailViewModel(
    private val networkLogRepo: NetworkLogRepository,
) : ViewModel() {

    private val entryId = MutableStateFlow<String?>(null)

    val uiState: StateFlow<NetworkLogDetailUiState> = entryId
        .filterNotNull()
        .combine(
            networkLogRepo.entries.catch { e ->
                MineLog.w(TAG, "observe network log entries failed", e)
                emit(emptyList())
            },
        ) { id, entries ->
            NetworkLogDetailUiState(loadedId = id, entry = entries.firstOrNull { it.id == id })
        }
        .catch { e ->
            MineLog.w(TAG, "combine network log detail failed", e)
            emit(NetworkLogDetailUiState(loadedId = entryId.value))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NetworkLogDetailUiState())

    private var body: RequestBodySession? = null

    internal fun bodySession(id: String): RequestBodySession = body?.takeIf { it.id == id }
        ?: RequestBodySession(id, viewModelScope, networkLogRepo::openRequestBody).also { body = it }

    // 由 Screen 的 LaunchedEffect 调用（id 来自路由参数）
    fun load(id: String) {
        entryId.value = id
    }

    private companion object {
        const val TAG = "NetworkLogDetailViewModel"
    }
}