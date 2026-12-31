package com.mine.mio.platform.rustcore

import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class PrivilegedDirItem(
    val name: String,
    val isDir: Boolean,
    val size: Long,
)

/**
 * Android 宿主机目录浏览、默认工作目录与跨 UID 特权文件桥接委托（供 Rust `AndroidHostFsBridge` 经 JNI `host_fs` 域调用）。
 */
interface AndroidHostFsDelegate {
    fun defaultWorkspaceDir(): String?
    fun allowedHostRoots(): List<String> = emptyList()
    suspend fun browseRoots(workspaceId: String): HostDirectoryRoots
    suspend fun listDirectories(workspaceId: String, path: String, includeFiles: Boolean): HostDirectoryListing
    suspend fun createDirectory(workspaceId: String, parentPath: String, name: String): String?
    suspend fun resolveDefaultDir(rawPath: String): String?

    fun privilegedIsActive(): Boolean = false
    suspend fun privilegedListDir(path: String, maxEntries: Int): List<PrivilegedDirItem> =
        error("当前宿主机未启用特权文件通道")
    suspend fun privilegedReadBytes(path: String, maxBytes: Int): Pair<ByteArray, Long> =
        error("当前宿主机未启用特权文件通道")
    suspend fun privilegedWriteBytes(path: String, bytes: ByteArray): Unit =
        error("当前宿主机未启用特权文件通道")
    suspend fun privilegedDelete(path: String): Int =
        error("当前宿主机未启用特权文件通道")
    suspend fun privilegedMove(sourcePath: String, destPath: String): Unit =
        error("当前宿主机未启用特权文件通道")
}

internal object AndroidHostFsBridge {

    private const val MAX_PRIV_WRITE_BYTES = 16 * 1024 * 1024
    private const val MAX_PRIV_WRITE_BASE64_CHARS = ((MAX_PRIV_WRITE_BYTES + 2) / 3) * 4

    private val wireJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    suspend fun handleHostFs(
        op: String,
        payload: JsonObject,
        provider: () -> AndroidHostFsDelegate?,
    ): JsonElement {
        val delegate = provider()
        if (op == "available") return JsonPrimitive(delegate != null)
        if (op == "priv_active") return JsonPrimitive(delegate?.privilegedIsActive() == true)
        if (op == "allowed_host_roots") {
            return buildJsonArray {
                delegate?.allowedHostRoots().orEmpty().forEach { add(JsonPrimitive(it)) }
            }
        }
        if (delegate == null) error("Android HostFsDelegate 未注入")
        return when (op) {
            "default_workspace_dir" -> {
                val dir = delegate.defaultWorkspaceDir()?.takeIf(String::isNotBlank)
                if (dir == null) JsonNull else JsonPrimitive(dir)
            }
            "browse_roots" -> {
                val roots = delegate.browseRoots(payload.str("workspaceId"))
                wireJson.encodeToJsonElement(HostDirectoryRoots.serializer(), roots)
            }
            "list_directories" -> {
                val listing = delegate.listDirectories(
                    workspaceId = payload.str("workspaceId"),
                    path = payload.str("path"),
                    includeFiles = payload.optBool("includeFiles") ?: false,
                )
                wireJson.encodeToJsonElement(HostDirectoryListing.serializer(), listing)
            }
            "create_directory" -> {
                val created = delegate.createDirectory(
                    workspaceId = payload.str("workspaceId"),
                    parentPath = payload.str("parentPath"),
                    name = payload.str("name"),
                )
                if (created == null) JsonNull else JsonPrimitive(created)
            }
            "resolve_default_dir" -> {
                val resolved = delegate.resolveDefaultDir(payload.str("path"))
                if (resolved == null) JsonNull else JsonPrimitive(resolved)
            }
            "priv_list_dir" -> {
                val items = delegate.privilegedListDir(
                    path = payload.str("path"),
                    maxEntries = (payload.optInt("maxEntries") ?: 500).coerceIn(1, 5_000),
                )
                buildJsonArray {
                    items.forEach { item ->
                        add(buildJsonObject {
                            put("name", item.name)
                            put("isDir", item.isDir)
                            put("size", item.size)
                        })
                    }
                }
            }
            "priv_read_bytes" -> {
                val (bytes, total) = delegate.privilegedReadBytes(
                    path = payload.str("path"),
                    maxBytes = (payload.optInt("maxBytes") ?: (512 * 1024)).coerceIn(1, 16 * 1024 * 1024),
                )
                buildJsonObject {
                    put("bytesBase64", Base64.getEncoder().encodeToString(bytes))
                    put("totalBytes", total)
                }
            }
            "priv_write_bytes" -> {
                val raw = payload.str("bytesBase64").trim()
                if (raw.length > MAX_PRIV_WRITE_BASE64_CHARS) {
                    error("priv_write_bytes 载荷超过 16 MiB 上限")
                }
                val bytes = Base64.getDecoder().decode(raw)
                if (bytes.size > MAX_PRIV_WRITE_BYTES) {
                    error("priv_write_bytes 载荷超过 16 MiB 上限")
                }
                delegate.privilegedWriteBytes(payload.str("path"), bytes)
                JsonPrimitive(true)
            }
            "priv_delete" -> JsonPrimitive(delegate.privilegedDelete(payload.str("path")))
            "priv_move" -> {
                delegate.privilegedMove(payload.str("source"), payload.str("dest"))
                JsonPrimitive(true)
            }
            else -> error("未知 host_fs 操作：$op")
        }
    }
}
