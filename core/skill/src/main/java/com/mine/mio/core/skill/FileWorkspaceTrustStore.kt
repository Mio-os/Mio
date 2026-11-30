package com.mine.mio.core.skill

import com.mine.mio.core.domain.workspace.WorkspaceHashes
import com.mine.mio.core.domain.workspace.WorkspaceTrustEntry
import com.mine.mio.core.domain.workspace.WorkspaceTrustState
import com.mine.mio.core.domain.workspace.WorkspaceTrustStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// 工作区零信任账本的文件级原子持久化实现（filesDir/workspace-trust.json，零 Room 变更）：
// 一旦已信任文件的 SHA-256 发生改变（例如 git pull 篡改），自动降级回 PENDING 要求重新确认。
class FileWorkspaceTrustStore(
    private val file: File,
) : WorkspaceTrustStore {

    private val lock = Any()
    private var loaded: MutableMap<String, WorkspaceTrustEntry>? = null

    override suspend fun checkOrRegister(
        workspaceRoot: String,
        relativePath: String,
        sha256: String,
        assetType: String,
    ): WorkspaceTrustState = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val map = ensureLoaded()
            val id = entryId(workspaceRoot, relativePath, assetType)
            val existing = map[id]
            val now = System.currentTimeMillis()
            if (existing != null && existing.sha256 == sha256) {
                return@synchronized existing.state
            }
            val next = WorkspaceTrustEntry(
                id = id,
                workspaceRoot = workspaceRoot,
                relativePath = relativePath,
                assetType = assetType,
                sha256 = sha256,
                state = WorkspaceTrustState.PENDING,
                updatedAt = now,
            )
            map[id] = next
            persist(map)
            next.state
        }
    }

    override suspend fun setState(id: String, state: WorkspaceTrustState): WorkspaceTrustEntry? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val map = ensureLoaded()
            val key = map.keys.firstOrNull { it == id || it.startsWith(id) } ?: return@synchronized null
            val existing = map[key] ?: return@synchronized null
            val updated = existing.copy(state = state, updatedAt = System.currentTimeMillis())
            map[key] = updated
            persist(map)
            updated
        }
    }

    override suspend fun listAll(state: WorkspaceTrustState?): List<WorkspaceTrustEntry> = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val values = ensureLoaded().values
            val filtered = if (state == null) values else values.filter { it.state == state }
            filtered.sortedWith(compareBy<WorkspaceTrustEntry> { it.state.ordinal }.thenBy { it.relativePath })
        }
    }

    override suspend fun reset(): Unit = withContext(Dispatchers.IO) {
        synchronized(lock) {
            loaded = linkedMapOf()
            file.delete()
            Unit
        }
    }

    private fun entryId(workspaceRoot: String, relativePath: String, assetType: String): String =
        WorkspaceHashes.sha256Hex("$assetType|$workspaceRoot|$relativePath").take(12)

    private fun ensureLoaded(): MutableMap<String, WorkspaceTrustEntry> {
        loaded?.let { return it }
        val parsed = if (file.isFile) {
            runCatching { json.decodeFromString<List<WorkspaceTrustEntry>>(file.readText()) }.getOrDefault(emptyList())
        } else emptyList()
        return parsed.associateByTo(linkedMapOf()) { it.id }.also { loaded = it }
    }

    private fun persist(map: Map<String, WorkspaceTrustEntry>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(json.encodeToString(map.values.toList()))
        runCatching {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.onFailure {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    }
}
