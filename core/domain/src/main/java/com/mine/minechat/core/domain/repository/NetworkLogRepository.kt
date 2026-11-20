package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.NetworkLogEntry
import kotlinx.coroutines.flow.Flow
import java.io.InputStream

// 网络抓包日志仓库：内存环形缓冲（不持久化），写入方为 OkHttp 调试拦截器，读取方为网络请求调试页
interface NetworkLogRepository {
    // 全部条目，最新在前
    val entries: Flow<List<NetworkLogEntry>>

    // 在工作线程打开完整请求体；调用方关闭流。
    fun openRequestBody(id: String): InputStream

    // 清空缓冲
    fun clear()
}
