package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.media.PlatformMediaCodec
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.tool.READ_IMAGE_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import java.io.File
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 图片读取工具 read_image（视觉通道消费方）：原图按内容哈希归口本地图库（已入库且哈希一致直接复用，
// 未入库或内容变更则导入图库），展示与模型视觉双通道共用稳定图库引用，不再生成 cache/read_*.jpg 副本。
class ReadImageTool(
    // 相对路径解析基目录（按序找第一个命中的文件）
    private val bases: List<File>,
    // 图库媒体仓库（解析 mio-image://v1/... 引用，并按 SHA-256 复用或导入本地原图）
    private val media: MediaRepository? = null,
    // 跨平台媒体编解码器（生产由 JVM/Android DI 注入，默认 Noop 避免把 java.awt 引入 core:tools）
    private val mediaCodec: PlatformMediaCodec = PlatformMediaCodec.Noop,
    // 会话工作目录解析（对齐 PresentTool，确保默认原生工作目录与绑定工作区的相对路径均可直达）
    private val workspaceRootFor: (suspend (sessionId: String) -> File?)? = null,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "读取图库或授权文件范围内的图片供模型分析，返回图片及尺寸、格式。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "path",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "mio-image:// 图库引用、file:// URI 或授权绝对路径；相对路径依次查找当前工作区、应用文件及上传目录、外部目录。可用 /workspace/ 或 /ext/ 前缀指定对应根。")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("path") })
        },
        source = ToolSource.LOCAL,
        group = READ_IMAGE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        val raw = arguments["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (raw.isEmpty()) return@withContext ToolResultContent("❌ 缺少参数 path。", isError = true)
        val isLibraryRef = raw.startsWith(LibraryImageReferencePrefix)
        val effectiveBases = if (workspaceRootFor != null && call.sessionId.isNotBlank()) {
            (listOfNotNull(workspaceRootFor.invoke(call.sessionId)) + bases).distinctBy { it.canonicalPath }
        } else {
            bases
        }
        val file = (if (isLibraryRef) {
            media?.localCopy(raw)?.takeIf { it.isFile }
        } else resolvePermittedImage(raw, effectiveBases, call))
            ?: return@withContext ToolResultContent("❌ 未找到可读取的图片：$raw", isError = true)

        val bounds = mediaCodec.probeImage(file)
        if (bounds == null || bounds.width <= 0 || bounds.height <= 0) {
            return@withContext ToolResultContent("❌ 无法解码为图片（文件损坏或格式不支持）：$raw", isError = true)
        }

        val uri = if (media != null) {
            if (isLibraryRef) raw
            else try {
                val name = if (media.ownsLocalImage(file)) "" else file.name
                media.importImage(ImageBytes { out -> file.inputStream().use { it.copyTo(out) } }, name)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                return@withContext ToolResultContent("❌ 图片入库失败：${e.message}", isError = true)
            }
        } else {
            "file://${file.toURI().rawPath}"
        }
        val format = bounds.mimeType?.substringAfter("/")?.uppercase(Locale.ROOT) ?: "未知格式"
        ToolResultContent(
            text = "✅ 已读取图片（${bounds.width}×${bounds.height} $format，引用：$uri）：$raw\n" +
                "图片已附进本轮对话，可直接描述或分析它。",
            // 双通道：images 回显用户聊天气泡、modelImages 回传模型（发包层按引用复用 URL 或按需编码）
            images = listOf(uri),
            modelImages = listOf(uri),
        )
    }

    companion object {
        const val TOOL_NAME = "read_image"
    }
}

internal fun resolvePermittedImage(raw: String, bases: List<File>, call: ToolCallContext): File? {
    val environment = call.permissionEnvironment ?: return resolveImageFile(raw, bases)
    val project = environment.workspacePath.takeIf { it.isNotEmpty() }?.let(::File)
    val external = environment.externalPath.takeIf { it.isNotEmpty() }?.let(::File)
    val path = raw.removePrefix("/")
    val (relative, roots) = when {
        path.startsWith("ext/") -> path.removePrefix("ext/") to listOfNotNull(external)
        path.startsWith("workspace/") -> path.removePrefix("workspace/") to listOfNotNull(project)
        else -> raw to (listOfNotNull(project) + bases + listOfNotNull(external))
    }
    val file = resolveImageFile(relative, roots)?.canonicalFile ?: return null
    return file.takeIf { candidate -> roots.any { candidate.toPath().startsWith(it.canonicalFile.toPath()) } }
}

// 路径解析（纯函数 JVM 可测）：file:// URI / 绝对路径直取；相对路径按 bases 顺序找第一个存在的文件。
// file:// 双回退：URI 解析出的 path 优先（已转义形态），解析失败/指向不存在时回退去前缀裸文本。
internal fun resolveImageFile(raw: String, bases: List<File>): File? = when {
    raw.startsWith("file://") -> {
        val stripped = raw.removePrefix("file://")
        val fromUri = runCatching { URI.create(raw).path }.getOrNull()?.takeIf { it.isNotBlank() }
        (fromUri?.let { File(it).takeIf { f -> f.isFile } })
            ?: File(stripped).takeIf { it.isFile }
    }
    File(raw).isAbsolute -> File(raw).takeIf { it.isFile }
    else -> bases.map { File(it, raw) }.firstOrNull { it.isFile }
}
