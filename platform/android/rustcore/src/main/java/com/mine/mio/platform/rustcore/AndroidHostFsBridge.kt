package com.mine.mio.platform.rustcore

import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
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
    suspend fun browseRoots(workenvId: String): HostDirectoryRoots
    suspend fun listDirectories(workenvId: String, path: String, includeFiles: Boolean): HostDirectoryListing
    suspend fun createDirectory(workenvId: String, parentPath: String, name: String): String?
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
        if (delegate == null) error("Android HostFsDelegate 未注入")
        return when (op) {
            "default_workspace_dir" -> {
                val dir = delegate.defaultWorkspaceDir()?.takeIf(String::isNotBlank)
                if (dir == null) JsonNull else JsonPrimitive(dir)
            }
            "browse_roots" -> {
                val roots = delegate.browseRoots(payload.str("workenvId"))
                wireJson.encodeToJsonElement(HostDirectoryRoots.serializer(), roots)
            }
            "list_directories" -> {
                val listing = delegate.listDirectories(
                    workenvId = payload.str("workenvId"),
                    path = payload.str("path"),
                    includeFiles = payload["includeFiles"]?.jsonPrimitive?.booleanOrNull ?: false,
                )
                wireJson.encodeToJsonElement(HostDirectoryListing.serializer(), listing)
            }
            "create_directory" -> {
                val created = delegate.createDirectory(
                    workenvId = payload.str("workenvId"),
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
                    maxEntries = payload["maxEntries"]?.jsonPrimitive?.intOrNull ?: 500,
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
                    maxBytes = payload["maxBytes"]?.jsonPrimitive?.intOrNull ?: (512 * 1024),
                )
                buildJsonObject {
                    put("bytesBase64", Base64.getEncoder().encodeToString(bytes))
                    put("totalBytes", total)
                }
            }
            "priv_write_bytes" -> {
                val bytes = Base64.getDecoder().decode(payload.str("bytesBase64"))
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

    private fun JsonObject.str(key: String): String =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull.orEmpty()
}
