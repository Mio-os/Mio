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

internal fun resolvePermittedImage(raw: String, bases: List<File>, call: ToolCallContext): File? {
    val environment = call.permissionEnvironment ?: return resolveLocalFile(raw, bases)
    val project = environment.workspacePath.takeIf { it.isNotEmpty() }?.let(::File)
    val external = environment.externalPath.takeIf { it.isNotEmpty() }?.let(::File)
    val path = raw.removePrefix("/")
    val (relative, roots) = when {
        path.startsWith("ext/") -> path.removePrefix("ext/") to listOfNotNull(external)
        path.startsWith("workspace/") -> path.removePrefix("workspace/") to listOfNotNull(project)
        else -> raw to (listOfNotNull(project) + bases + listOfNotNull(external))
    }
    val file = resolveLocalFile(relative, roots)?.canonicalFile ?: return null
    return file.takeIf { candidate -> roots.any { candidate.toPath().startsWith(it.canonicalFile.toPath()) } }
}

private fun resolveLocalFile(raw: String, bases: List<File>): File? = when {
    raw.startsWith("file://") -> {
        val stripped = raw.removePrefix("file://")
        val fromUri = runCatching { URI.create(raw).path }.getOrNull()?.takeIf { it.isNotBlank() }
        (fromUri?.let { File(it).takeIf { f -> f.isFile } })
            ?: File(stripped).takeIf { it.isFile }
    }
    File(raw).isAbsolute -> File(raw).takeIf { it.isFile }
    else -> bases.map { File(it, raw) }.firstOrNull { it.isFile }
}
