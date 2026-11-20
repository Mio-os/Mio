package com.mine.minechat.feature.netcapture

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.NetworkLogRepository
import com.mine.minechat.core.model.NetworkLogEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

// 网络抓包页 ViewModel：只读展示 core:network 采集的请求列表（环形缓冲 50 条）+ 清空
class NetworkCaptureViewModel(
    private val networkLogRepo: NetworkLogRepository,
) : ViewModel() {

    val entries: StateFlow<List<NetworkLogEntry>> = networkLogRepo.entries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun onClearClick() { viewModelScope.launch(Dispatchers.IO) { networkLogRepo.clear() } }
}
