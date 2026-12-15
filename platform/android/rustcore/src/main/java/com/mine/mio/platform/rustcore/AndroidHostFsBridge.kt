package com.mine.mio.platform.rustcore

import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Android 宿主机目录浏览与默认工作目录桥接委托（供 Rust `AndroidHostFsBridge` 经 JNI `host_fs` 域调用）。
 */
interface AndroidHostFsDelegate {
    fun defaultWorkspaceDir(): String?
    suspend fun browseRoots(workenvId: String): HostDirectoryRoots
    suspend fun listDirectories(workenvId: String, path: String, includeFiles: Boolean): HostDirectoryListing
    suspend fun createDirectory(workenvId: String, parentPath: String, name: String): String?
    suspend fun resolveDefaultDir(rawPath: String): String?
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
            else -> error("未知 host_fs 操作：$op")
        }
    }

    private fun JsonObject.str(key: String): String =
        this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull.orEmpty()
}
