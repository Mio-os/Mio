package com.mine.minechat.feature.netcapture

import com.mine.minechat.core.model.NetworkLogEntry

// 请求详情页状态：entry 为 null 表示该条已不在缓冲，页面据此给空态
data class NetworkLogDetailUiState(
    val loadedId: String? = null,
    val entry: NetworkLogEntry? = null,
)