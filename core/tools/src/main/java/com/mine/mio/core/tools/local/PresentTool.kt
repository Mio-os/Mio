package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.tool.INTERACTION_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import java.io.File
import java.net.URI
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 交付工具 present（#72 M4）：把一个已存在的文件宣告为本次任务的成品——对话里产出交付卡
// （文件名 + 说明 + 打开按钮，打开走系统查看器）。basesFor = 相对路径的解析基目录（工作区根/上传目录等）。
class PresentTool(
    private val basesFor: suspend (sessionId: String) -> List<File>,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "将已存在的文件作为本次任务的交付物展示给用户。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "path",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "文件位置：工作区相对路径、file:// URI 或绝对路径")
                        },
                    )
                    put(
                        "description",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "一句话说明这个交付物是什么（显示在卡片上）")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("path"); add("description") })
        },
        source = ToolSource.LOCAL,
        group = INTERACTION_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val path = arguments["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (path.isEmpty()) return ToolResultContent("❌ 缺少参数 path。", isError = true)
        val description = arguments["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (description.isEmpty()) return ToolResultContent("❌ 缺少参数 description。", isError = true)
        val file = resolvePermittedImage(path, basesFor(call.sessionId), call)
            ?: return ToolResultContent("❌ 文件不存在：$path（工作区相对路径、file:// URI 或绝对路径）", isError = true)
        return ToolResultContent(
            text = "✅ 已交付：${file.name}（$description）——交付卡已展示给用户，可点开查看。",
            deliverables = listOf(ChatMessagePart.Deliverable(path = "file://" + file.absolutePath, description = description)),
        )
    }

    companion object {
        const val TOOL_NAME = "present"
    }
}

private val WINDOWS_DRIVE_PREFIX = Regex("^[A-Za-z]:[/\\\\]")

private fun isUncOrDevicePath(path: String): Boolean {
    val t = path.trim()
    return t.startsWith("\\\\") || t.startsWith("//")
}

internal fun resolvePermittedImage(raw: String, bases: List<File>, call: ToolCallContext): File? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.contains('\u0000') || isUncOrDevicePath(trimmed)) return null
    val environment = call.permissionEnvironment
    val (relative, roots) = if (environment == null) {
        trimmed to bases
    } else {
        val project = environment.workspacePath.takeIf { it.isNotEmpty() }?.let(::File)
        val external = environment.externalPath.takeIf { it.isNotEmpty() }?.let(::File)
        val path = trimmed.removePrefix("/")
        when {
            path.startsWith("ext/") -> path.removePrefix("ext/") to listOfNotNull(external)
            path.startsWith("workspace/") -> path.removePrefix("workspace/") to listOfNotNull(project)
            else -> trimmed to (listOfNotNull(project) + bases + listOfNotNull(external))
        }
    }
    if (isUncOrDevicePath(relative) || roots.isEmpty()) return null
    val canonicalRoots = roots.mapNotNull { root ->
        runCatching { root.toPath().toRealPath() }.getOrNull()
            ?: runCatching { root.canonicalFile.toPath() }.getOrNull()
    }
    if (canonicalRoots.isEmpty()) return null
    val candidate = resolveLocalFile(relative, roots)
        ?.let { runCatching { it.toPath().toRealPath() }.getOrNull() }
        ?: return null
    return candidate.toFile().takeIf { canonicalRoots.any { root -> candidate.startsWith(root) } }
}

private fun resolveLocalFile(raw: String, bases: List<File>): File? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.contains('\u0000') || isUncOrDevicePath(trimmed)) return null
    if (trimmed.startsWith("file://", ignoreCase = true)) {
        val stripped = trimmed.substring("file://".length)
        if (stripped.isEmpty() || isUncOrDevicePath(stripped)) return null
        val candidatePath = if (WINDOWS_DRIVE_PREFIX.containsMatchIn(stripped)) {
            stripped
        } else {
            val parsedUri = runCatching { URI.create(trimmed) }.getOrNull() ?: return null
            if (!parsedUri.scheme.equals("file", ignoreCase = true)) return null
            if (!parsedUri.authority.isNullOrEmpty() || !parsedUri.rawAuthority.isNullOrEmpty()) return null
            runCatching { File(parsedUri).path }.getOrNull()
                ?: parsedUri.path?.takeIf { it.isNotBlank() }
                ?: return null
        }
        if (isUncOrDevicePath(candidatePath) || candidatePath.contains('\u0000')) return null
        return File(candidatePath).takeIf { !isUncOrDevicePath(it.path) && it.isFile }
    }
    val direct = File(trimmed)
    if (direct.isAbsolute) {
        return direct.takeIf { !isUncOrDevicePath(it.path) && it.isFile }
    }
    return bases.asSequence()
        .map { File(it, trimmed) }
        .firstOrNull { !isUncOrDevicePath(it.path) && it.isFile }
}
