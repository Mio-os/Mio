package com.mine.minechat.feature.netcapture

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.NetworkLogRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn

// 请求详情页 VM：按 id 订阅抓包列表流（条目持续变化），被挤掉/清空即映射成空态
class NetworkLogDetailViewModel(
    networkLogRepo: NetworkLogRepository,
) : ViewModel() {

    private val entryId = MutableStateFlow<String?>(null)

    val uiState: StateFlow<NetworkLogDetailUiState> = entryId
        .filterNotNull()
        .combine(networkLogRepo.entries) { id, entries ->
            NetworkLogDetailUiState(entry = entries.firstOrNull { it.id == id })
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NetworkLogDetailUiState())

    // 由 Screen 的 LaunchedEffect 调用（id 来自路由参数）
    fun load(id: String) {
        entryId.value = id
    }
}