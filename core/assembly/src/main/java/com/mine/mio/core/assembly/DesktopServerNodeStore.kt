package com.mine.mio.core.assembly

import com.mine.mio.core.remote.ServerNodeStore
import com.mine.mio.core.repository.security.ApiKeyCipher
import com.mine.mio.core.repository.security.LocalFileAesKeyCipher
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import com.mine.mio.core.server.api.ServerNodeProfile
import com.mine.mio.core.server.api.ServerProtocol
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
private data class DesktopStoredNodeFile(
    val activeNodeId: String = LOCAL_NODE_ID,
    val nodes: List<DesktopStoredNodeItem> = emptyList(),
)

@Serializable
private data class DesktopStoredNodeItem(
    val id: String,
    val name: String,
    val baseUrl: String,
    val encryptedToken: String = "",
    val lastNodeId: String = "",
    val lastOsName: String = "",
    val lastCapabilities: Set<String> = emptySet(),
)

/**
 * 纯 JVM 桌面端加密服务器节点存储（与 Android `EncryptedFileServerNodeStore` 同构）：
 * 令牌经 `LocalFileAesKeyCipher`（AES-256-GCM）加密后原子落盘，不留明文，支持 Windows / Linux 客户端跨重启持久记住 Android / 桌面 / 云端对等节点。
 */
class DesktopServerNodeStore(
    private val file: File,
    private val cipher: ApiKeyCipher,
) : ServerNodeStore {

    constructor(noBackupDir: File) : this(
        file = File(noBackupDir, "server_nodes.json"),
        cipher = LocalFileAesKeyCipher(File(noBackupDir, "server_nodes.key")),
    )

    private val mutex = Mutex()
    private val _nodes = MutableStateFlow<List<ServerNodeProfile>>(emptyList())
    override val nodes: StateFlow<List<ServerNodeProfile>> = _nodes.asStateFlow()

    private val _activeNodeId = MutableStateFlow(LOCAL_NODE_ID)
    override val activeNodeId: StateFlow<String> = _activeNodeId.asStateFlow()

    init {
        loadFromDisk()
    }

    private fun loadFromDisk() {
        if (!file.isFile) return
        val stored = runCatching {
            ServerProtocol.json.decodeFromString<DesktopStoredNodeFile>(file.readText())
        }.getOrNull() ?: return
        _activeNodeId.value = stored.activeNodeId.ifBlank { LOCAL_NODE_ID }
        _nodes.value = stored.nodes.map { item ->
            ServerNodeProfile(
                id = item.id,
                name = item.name,
                baseUrl = item.baseUrl,
                token = if (item.encryptedToken.isBlank()) "" else runCatching { cipher.decrypt(item.encryptedToken) }.getOrDefault(""),
                lastNodeId = item.lastNodeId,
                lastOsName = item.lastOsName,
                lastCapabilities = item.lastCapabilities,
            )
        }
    }

    override suspend fun upsert(profile: ServerNodeProfile) = mutex.withLock {
        if (profile.isLocal) return@withLock
        val list = _nodes.value.toMutableList()
        val idx = list.indexOfFirst { it.id == profile.id }
        if (idx >= 0) list[idx] = profile else list += profile
        _nodes.value = list
        persistLocked()
    }

    override suspend fun delete(id: String) = mutex.withLock {
        if (id == LOCAL_NODE_ID) return@withLock
        _nodes.value = _nodes.value.filterNot { it.id == id }
        if (_activeNodeId.value == id) _activeNodeId.value = LOCAL_NODE_ID
        persistLocked()
    }

    override suspend fun setActiveNodeId(id: String) = mutex.withLock {
        _activeNodeId.value = id.ifBlank { LOCAL_NODE_ID }
        persistLocked()
    }

    private suspend fun persistLocked(): Unit = withContext(Dispatchers.IO) {
        val payload = DesktopStoredNodeFile(
            activeNodeId = _activeNodeId.value,
            nodes = _nodes.value.map { p ->
                DesktopStoredNodeItem(
                    id = p.id,
                    name = p.name,
                    baseUrl = p.baseUrl,
                    encryptedToken = if (p.token.isBlank()) "" else cipher.encrypt(p.token),
                    lastNodeId = p.lastNodeId,
                    lastOsName = p.lastOsName,
                    lastCapabilities = p.lastCapabilities,
                )
            },
        )
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(ServerProtocol.json.encodeToString(payload).toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Throwable) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
