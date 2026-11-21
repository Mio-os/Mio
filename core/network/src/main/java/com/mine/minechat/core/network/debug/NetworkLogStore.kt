package com.mine.minechat.core.network.debug

import com.mine.minechat.core.domain.repository.NetworkLogRepository
import com.mine.minechat.core.model.NetworkLogEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.nio.file.Files

internal const val MaxEntries = 50
internal const val MaxRequestCacheBytes = 64L * 1024 * 1024
internal const val MaxResponseChars = 8_000_000L

// 请求文件与内存响应独立计量。最新一条即使单独超预算也保留完整。
internal fun trimNetworkLogs(entries: List<NetworkLogEntry>): List<NetworkLogEntry> {
    var requestBytes = 0L
    var responseChars = 0L
    var size = 0
    for (entry in entries) {
        requestBytes += entry.requestBodyBytes ?: 0L
        responseChars += entry.responseBody?.length ?: 0
        if (size >= MaxEntries || size > 0 && (requestBytes > MaxRequestCacheBytes || responseChars > MaxResponseChars)) break
        size++
    }
    return entries.take(size)
}

class NetworkLogStore(private val cacheDirectory: File? = null) : NetworkLogRepository {
    private val state = MutableStateFlow<List<NetworkLogEntry>>(emptyList())
    override val entries = state.asStateFlow()

    // 首次文件访问发生在 OkHttp 工作线程。重启后旧进程的临时正文随索引一起过期。
    private val directory by lazy {
        val dir = cacheDirectory ?: Files.createTempDirectory("network-requests").toFile()
        dir.mkdirs()
        dir.listFiles { file -> file.name.endsWith(".body") }?.forEach { it.delete() }
        dir
    }

    internal fun capture(id: String, write: (File) -> Unit): Long {
        val file = directory.resolve("$id.body")
        try {
            write(file)
            return file.length()
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    @Synchronized
    override fun openRequestBody(id: String): InputStream {
        if (state.value.none { it.id == id && it.requestBodyBytes != null }) throw FileNotFoundException(id)
        return directory.resolve("$id.body").inputStream()
    }

    fun append(entry: NetworkLogEntry) = change { listOf(entry) + it }

    fun update(id: String, transform: (NetworkLogEntry) -> NetworkLogEntry) = change { entries ->
        entries.map { if (it.id == id) transform(it) else it }
    }

    override fun clear() = change { emptyList() }

    private fun change(transform: (List<NetworkLogEntry>) -> List<NetworkLogEntry>) {
        val evicted = synchronized(this) {
            val previous = state.value
            val retained = trimNetworkLogs(transform(previous))
            state.value = retained
            // append/update 保留原顺序，只有旧队尾会被淘汰。
            val oldest = retained.lastOrNull()?.id
            previous.takeLastWhile { it.id != oldest }
        }
        for (entry in evicted) {
            if (entry.requestBodyBytes != null) directory.resolve("${entry.id}.body").delete()
        }
    }
}
