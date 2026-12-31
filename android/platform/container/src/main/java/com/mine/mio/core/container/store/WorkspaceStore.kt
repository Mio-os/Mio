package com.mine.mio.core.container.store

import com.mine.mio.core.model.Workspace
import com.mine.mio.core.model.readStreamBounded
import com.mine.mio.core.container.env.HostDirectoryPathPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

// 工作区本地存储（filesDir/workspaces/workspaces.json，与 Rust 1:1 对齐）：
// 首次启动且无记录时自动播种一个指向当前节点默认真实目录的初始工作区；
// 删除工作区只删 JSON 记录，绝不删除磁盘目录。
class WorkspaceStore(
    private val workspacesDir: File,
    private val defaultDirProvider: () -> File,
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private val trigger = MutableStateFlow(0)

    val workspaces: Flow<List<Workspace>> = trigger
        .map { loadAll() }
        .flowOn(Dispatchers.IO)

    private fun storeFile(): File = File(workspacesDir, "workspaces.json")

    @Synchronized
    fun listAll(): List<Workspace> = loadAll()

    @Synchronized
    fun getById(id: String): Workspace? = loadAll().firstOrNull { it.id == id }

    @Synchronized
    fun create(name: String, path: String): Workspace {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "工作区名称不能为空" }
        val target = File(path.trim()).canonicalFile
        require(target.isDirectory && target.canRead()) { "目录不存在或不可读：$path" }
        val now = System.currentTimeMillis()
        val created = Workspace(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            path = HostDirectoryPathPolicy.normalizeDisplay(target),
            createdAt = now,
            updatedAt = now,
        )
        val current = loadAll()
        writeAll(current + created)
        bump()
        return created
    }

    @Synchronized
    fun rename(id: String, name: String) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        val current = loadAll()
        if (current.none { it.id == id }) return
        val now = System.currentTimeMillis()
        writeAll(current.map { if (it.id == id) it.copy(name = cleanName, updatedAt = now) else it })
        bump()
    }

    @Synchronized
    fun updateAvatar(id: String, avatar: String) {
        val clean = avatar.trim()
        val current = loadAll()
        if (current.none { it.id == id }) return
        val now = System.currentTimeMillis()
        writeAll(current.map { if (it.id == id) it.copy(avatar = clean, updatedAt = now) else it })
        bump()
    }

    @Synchronized
    fun delete(id: String) {
        val current = loadAll()
        val next = current.filterNot { it.id == id }
        if (next.size == current.size) return
        writeAll(next)
        bump()
    }

    private fun loadAll(): List<Workspace> {
        val file = storeFile()
        if (!file.isFile) {
            // 首次全新启动：自动播种一个指向默认真实目录的工作区，避免空无一物或虚拟「日常」分组。
            val dir = runCatching { defaultDirProvider().apply { mkdirs() }.canonicalFile }
                .getOrElse { defaultDirProvider() }
            val now = System.currentTimeMillis()
            val seed = listOf(
                Workspace(
                    id = DEFAULT_WORKSPACE_ID,
                    name = DEFAULT_WORKSPACE_NAME,
                    path = HostDirectoryPathPolicy.normalizeDisplay(dir),
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            writeAll(seed)
            return seed
        }
        return runCatching {
            val text = file.inputStream().use { readStreamBounded(it, MAX_STORE_BYTES) }.toString(Charsets.UTF_8)
            json.decodeFromString<List<Workspace>>(text)
                .sortedBy { it.createdAt }
        }.getOrDefault(emptyList())
    }

    private fun writeAll(items: List<Workspace>) {
        val file = storeFile()
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "workspaces.json.tmp-${System.nanoTime()}")
        tmp.writeText(json.encodeToString(items))
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun bump() {
        trigger.value++
    }

    companion object {
        const val DEFAULT_WORKSPACE_ID = "default"
        const val DEFAULT_WORKSPACE_NAME = "默认工作区"
        private const val MAX_STORE_BYTES = 4 * 1024 * 1024
    }
}
