package com.mine.minechat.core.network.debug

import com.mine.minechat.core.domain.repository.NetworkLogRepository
import com.mine.minechat.core.model.NetworkLogEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

// 环形缓冲两条闸：条数（最近 50 条）+ 正文字符总预算（800 万，真正的内存上界），超出从最旧挤，至少留 1 条
internal const val MaxEntries = 50
internal const val MaxTotalBodyChars = 8_000_000

// 单条占用的正文字符数：请求体 + 响应体
internal fun bodyCharsOf(entry: NetworkLogEntry): Int =
    (entry.requestBody?.length ?: 0) + (entry.responseBody?.length ?: 0)

// 环形缓冲裁剪（纯函数）：先按条数截断，再按正文总预算从最旧挤；永远至少留 1 条
internal fun trimNetworkLogs(entries: List<NetworkLogEntry>): List<NetworkLogEntry> {
    val capped = entries.take(MaxEntries)
    var total = capped.sumOf { bodyCharsOf(it) }
    if (total <= MaxTotalBodyChars) return capped
    var end = capped.size
    while (end > 1) {
        total -= bodyCharsOf(capped[end - 1])
        end--
        if (total <= MaxTotalBodyChars) break
    }
    return capped.take(end)
}

// 网络抓包内存仓库：环形缓冲最近条目（最新在前），OkHttp 线程写入、UI 经 Flow 订阅
class NetworkLogStore : NetworkLogRepository {

    private val _entries = MutableStateFlow<List<NetworkLogEntry>>(emptyList())
    override val entries: Flow<List<NetworkLogEntry>> = _entries.asStateFlow()

    // 新条目入队（队首），超出预算的旧条目被挤掉
    fun append(entry: NetworkLogEntry) {
        _entries.update { trimNetworkLogs(listOf(entry) + it) }
    }

    // 按 id 就地更新（补响应信息）；找不到 id 则忽略
    fun update(id: String, transform: (NetworkLogEntry) -> NetworkLogEntry) {
        _entries.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    override fun clear() {
        _entries.value = emptyList()
    }
}