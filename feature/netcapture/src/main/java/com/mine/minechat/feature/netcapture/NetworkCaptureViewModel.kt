package com.mine.minechat.feature.netcapture

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.NetworkLogRepository
import com.mine.minechat.core.model.NetworkLogEntry
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/**
 * 网络请求抓包页：实时请求列表（内存环形缓冲，上限 50 条，新请求在前）+ 清空。
 * 数据源是 core:network 的调试拦截器，页面只读展示，不发起任何请求。
 */
class NetworkCaptureViewModel(
    private val networkLogRepo: NetworkLogRepository,
) : ViewModel() {

    val entries: StateFlow<List<NetworkLogEntry>> = networkLogRepo.entries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun onClearClick() = networkLogRepo.clear()
}
