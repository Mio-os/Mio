package com.mine.minechat.feature.netcapture

import com.mine.minechat.core.model.NetworkLogEntry

/**
 * 请求详情页状态。
 * [entry] 为 null = 缓冲里已没有这一条——可能被新请求挤出环形缓冲、被「清空」，或页面刚挂载还没读到。
 * 页面据此给空态，而不是崩/白屏。
 */
data class NetworkLogDetailUiState(
    val entry: NetworkLogEntry? = null,
)