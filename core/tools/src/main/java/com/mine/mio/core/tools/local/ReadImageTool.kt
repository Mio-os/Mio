package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.media.JvmMediaCodec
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 图片读取工具 read_image（视觉通道消费方）：经 PlatformMediaCodec 解码 + 长边降采样后以 modelImages 回传，
// 由回填协议转成紧随的 user 图片消息进下一步请求——模型真正「看到」这张图（三协议通吃，纯 JVM 与 Android 共用）。
class ReadImageTool(
    // 相对路径解析基目录（按序找第一个命中的文件）
    private val bases: List<File>,
    // 降采样产物落盘目录
    private val outDir: File,
    // 图库媒体仓库（解析 mio-image://v1/... 引用）
    private val media: MediaRepository? = null,
    // 跨平台媒体编解码器（纯 JVM 默认 JvmMediaCodec，Android 注入 AndroidMediaCodec）
    private val mediaCodec: PlatformMediaCodec = JvmMediaCodec,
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
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        val raw = arguments["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (raw.isEmpty()) return@withContext ToolResultContent("❌ 缺少参数 path。", isError = true)
        val file = (if (raw.startsWith(LibraryImageReferencePrefix)) {
            media?.localCopy(raw)?.takeIf { it.isFile }
        } else resolvePermittedImage(raw, bases, call))
            ?: return@withContext ToolResultContent("❌ 未找到可读取的图片：$raw", isError = true)

        val bounds = mediaCodec.probeImage(file)
        if (bounds == null || bounds.width <= 0 || bounds.height <= 0) {
            return@withContext ToolResultContent("❌ 无法解码为图片（文件损坏或格式不支持）：$raw", isError = true)
        }
        val encoded = mediaCodec.encodeJpeg(
            file = file,
            maxEdge = MAX_EDGE,
            quality = JPEG_QUALITY,
            normalizeExif = false,
        ) ?: return@withContext ToolResultContent("❌ 图片解码失败：$raw", isError = true)

        val out = runCatching { writeDownsampled(encoded.bytes) }
            .getOrElse { return@withContext ToolResultContent("❌ 图片落盘失败：${it.message}", isError = true) }
        val uri = "file://" + out.absolutePath
        val format = bounds.mimeType?.substringAfter("/")?.uppercase(Locale.ROOT) ?: "未知格式"
        ToolResultContent(
            text = "✅ 已读取图片（原 ${bounds.width}×${bounds.height} $format，发送 ${encoded.width}×${encoded.height}）：$raw\n" +
                "图片已附进本轮对话，可直接描述或分析它。",
            // 双通道：images 回显用户、modelImages 回传模型（视觉通道）
            images = listOf(uri),
            modelImages = listOf(uri),
        )
    }

    // 降采样产物落盘（internal 语义同 ImageGenTools 的 writeImageFile）
    private fun writeDownsampled(bytes: ByteArray): File {
        if (!outDir.exists() && !outDir.mkdirs() && !outDir.exists()) error("无法创建目录 ${outDir.absolutePath}")
        val suffix = String.format(Locale.ROOT, "%04x", (0..0xFFFF).random())
        val file = File(outDir, "read_${System.currentTimeMillis()}_$suffix.jpg")
        file.writeBytes(bytes)
        return file
    }

    companion object {
        const val TOOL_NAME = "read_image"
        const val MAX_EDGE = 2048
        const val JPEG_QUALITY = 90
    }
}

// 降采样步长（2 的幂，纯函数 JVM 可测）：解码时粗降采样，剩余余量由精确缩放收口。
fun sampleSizeFor(width: Int, height: Int, maxEdge: Int): Int {
    var sample = 1
    val longEdge = maxOf(width, height)
    while (longEdge / (sample * 2) >= maxEdge) sample *= 2
    return sample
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
