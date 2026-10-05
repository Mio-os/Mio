package com.mine.minechat.core.network.debug

import com.mine.minechat.core.domain.repository.NetworkLogRepository
import com.mine.minechat.core.model.NetworkLogEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

// 环形缓冲容量：只留最近 50 条请求（内存态，不持久化）
private const val MaxEntries = 50

/**
 * 网络抓包内存仓库：环形缓冲最近 [MaxEntries] 条，最新在前；OkHttp 线程写入，UI 经 Flow 订阅。
 * 拦截器先 append（请求发出即上屏），响应到达 / 失败后 update 补齐状态码、耗时、错误。
 */
class NetworkLogStore : NetworkLogRepository {

    private val _entries = MutableStateFlow<List<NetworkLogEntry>>(emptyList())
    override val entries: Flow<List<NetworkLogEntry>> = _entries.asStateFlow()

    /** 新条目入队（队首），超出容量挤掉最旧的。 */
    fun append(entry: NetworkLogEntry) {
        _entries.update { (listOf(entry) + it).take(MaxEntries) }
    }

    /** 按 id 就地更新（补响应信息）；找不到 id 则忽略。 */
    fun update(id: String, transform: (NetworkLogEntry) -> NetworkLogEntry) {
        _entries.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    override fun clear() {
        _entries.value = emptyList()
    }
}
