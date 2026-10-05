package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.NetworkLogEntry
import kotlinx.coroutines.flow.Flow

/**
 * 网络抓包日志：内存环形缓冲（最近 N 条，不持久化），「网络请求」调试页订阅实时查看。
 * 写入方是 core:network 的 OkHttp 调试拦截器；读取方是 feature/netcapture。
 */
interface NetworkLogRepository {
    /** 全部条目，最新在前。 */
    val entries: Flow<List<NetworkLogEntry>>

    /** 清空缓冲。 */
    fun clear()
}
