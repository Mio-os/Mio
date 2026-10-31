package com.mine.minechat.core.network.debug

import com.mine.minechat.core.domain.repository.NetworkLogRepository
import com.mine.minechat.core.model.NetworkLogEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

// 环形缓冲两条闸：条数（只留最近 50 条请求，内存态不持久化）+ 正文字符总预算。
// 单条上限：请求体 1M 字符、响应体 50 万字符（长会话请求体常态），若只按条数封顶，
// 50 × 1.5M = 75MB 级会吃穿堆 ⇒ 总预算（800 万字符 ≈ UTF-16 16MB）是真正的上界；
// 超出时从最旧的条目开始挤，至少保留 1 条。
internal const val MaxEntries = 50
internal const val MaxTotalBodyChars = 8_000_000

/** 单条占用的正文字符数：请求体 + 响应体（响应体采集不额外放宽总预算，两者共用同一本账）。 */
internal fun bodyCharsOf(entry: NetworkLogEntry): Int =
    (entry.requestBody?.length ?: 0) + (entry.responseBody?.length ?: 0)

/**
 * 环形缓冲裁剪（纯函数，JVM 单测直钉）：先按条数截断，再按正文字符总预算从尾部（最旧）挤。
 * 单条自身就超预算时仍保留它——**永远至少留 1 条**，否则刚抓到的请求会看不见。
 */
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

/**
 * 网络抓包内存仓库：环形缓冲最近 [MaxEntries] 条且正文（请求体 + 响应体）总字符 ≤ [MaxTotalBodyChars]，
 * 最新在前；OkHttp 线程写入，UI 经 Flow 订阅。拦截器先 append（请求发出即上屏），响应头到达 / 失败后
 * update 补状态码、耗时、错误；响应体在流式接收期间按 [ResponseFlushIntervalMs] 增量回写（边生成边看），
 * 收口后定稿。
 */
class NetworkLogStore : NetworkLogRepository {

    private val _entries = MutableStateFlow<List<NetworkLogEntry>>(emptyList())
    override val entries: Flow<List<NetworkLogEntry>> = _entries.asStateFlow()

    /** 新条目入队（队首），超出条数 / 正文预算的旧条目被挤掉。 */
    fun append(entry: NetworkLogEntry) {
        _entries.update { trimNetworkLogs(listOf(entry) + it) }
    }

    /** 按 id 就地更新（补响应信息）；找不到 id 则忽略（条目可能已被环形缓冲挤掉）。 */
    fun update(id: String, transform: (NetworkLogEntry) -> NetworkLogEntry) {
        _entries.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    override fun clear() {
        _entries.value = emptyList()
    }
}