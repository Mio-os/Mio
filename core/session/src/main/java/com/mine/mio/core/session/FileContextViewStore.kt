package com.mine.mio.core.session

import com.mine.mio.core.domain.context.ContextViewState
import com.mine.mio.core.domain.context.ContextViewStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

// 会话无损上下文视图的文件级持久化实现（filesDir/context-views/<sessionId>.json，零 Room 变更）：
// 按 sessionId 独立原子落盘，带进程内读缓存，删会话调用 clear 自动清盘。
class FileContextViewStore(
    private val rootDir: File,
) : ContextViewStore {

    private val cache = ConcurrentHashMap<String, ContextViewState>()
    private val locks = ConcurrentHashMap<String, Any>()

    override suspend fun get(sessionId: String): ContextViewState {
        if (sessionId.isBlank()) return ContextViewState.EMPTY
        cache[sessionId]?.let { return it }
        return withContext(Dispatchers.IO) {
            synchronized(lockFor(sessionId)) {
                cache[sessionId] ?: readFromDisk(sessionId).also { cache[sessionId] = it }
            }
        }
    }

    override suspend fun update(
        sessionId: String,
        transform: (ContextViewState) -> ContextViewState,
    ): ContextViewState {
        if (sessionId.isBlank()) return ContextViewState.EMPTY
        return withContext(Dispatchers.IO) {
            synchronized(lockFor(sessionId)) {
                val current = cache[sessionId] ?: readFromDisk(sessionId)
                val updated = transform(current)
                val next = if (updated == current) current else updated.copy(revision = current.revision + 1L)
                cache[sessionId] = next
                if (next.isEmpty) {
                    fileFor(sessionId).delete()
                } else {
                    writeAtomically(fileFor(sessionId), json.encodeToString(next))
                }
                next
            }
        }
    }

    override suspend fun clear(sessionId: String) {
        if (sessionId.isBlank()) return
        withContext(Dispatchers.IO) {
            synchronized(lockFor(sessionId)) {
                cache.remove(sessionId)
                fileFor(sessionId).delete()
            }
        }
    }

    private fun lockFor(sessionId: String): Any = locks.computeIfAbsent(sessionId) { Any() }

    private fun fileFor(sessionId: String): File {
        val safe = sessionId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(rootDir, "$safe.json")
    }

    private fun readFromDisk(sessionId: String): ContextViewState {
        val file = fileFor(sessionId)
        if (!file.isFile) return ContextViewState.EMPTY
        return runCatching { json.decodeFromString<ContextViewState>(file.readText()) }
            .getOrDefault(ContextViewState.EMPTY)
    }

    private fun writeAtomically(target: File, text: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(text)
        runCatching {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.onFailure {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    }
}
