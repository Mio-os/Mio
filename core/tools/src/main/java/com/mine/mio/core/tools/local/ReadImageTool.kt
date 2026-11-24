package com.mine.mio.core.tools.local

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 图片读取工具 read_image（视觉通道消费方）：本地图片解码 + 长边降采样后以 modelImages 回传，
// 由回填协议转成紧随的 user 图片消息进下一步请求——模型真正「看到」这张图（三协议通吃）。
// 主场景：查看 generate_image 的产物、检查落盘的图片文件。
class ReadImageTool(
    // 相对路径解析基目录（按序找第一个命中的文件）
    private val bases: List<File>,
    // 降采样产物落盘目录
    private val outDir: File,
    // 图库媒体仓库（解析 mio-image://v1/... 引用）
    private val media: MediaRepository? = null,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "读取一张本地图片给模型看（视觉输入）：解码降采样后作为图片附进对话并返回尺寸/格式。" +
            "适合查看 generate_image 生成的图片、检查落盘的图片文件。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "path",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "图片位置：mio-image:// 图库引用、file:// URI 或绝对路径；相对路径按应用文件目录（含上传目录）解析")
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
        val file = resolveMediaReference(raw) ?: resolvePermittedImage(raw, bases, call)
            ?: return@withContext ToolResultContent("❌ 图片不存在：$raw（支持 mio-image:// 引用、file:// URI、绝对路径、应用目录相对路径）", isError = true)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return@withContext ToolResultContent("❌ 无法解码为图片（文件损坏或格式不支持）：$raw", isError = true)
        }
        val sample = sampleSizeFor(bounds.outWidth, bounds.outHeight, MAX_EDGE)
        val decoded = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return@withContext ToolResultContent("❌ 图片解码失败：$raw", isError = true)
        // 2 的幂粗降采样后的余量由精确缩放收口
        val bitmap = if (maxOf(decoded.width, decoded.height) > MAX_EDGE) {
            val scale = MAX_EDGE.toFloat() / maxOf(decoded.width, decoded.height)
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            decoded
        }

        val out = runCatching { writeDownsampled(bitmap) }
            .getOrElse { return@withContext ToolResultContent("❌ 图片落盘失败：${it.message}", isError = true) }
        val uri = "file://" + out.absolutePath
        val format = bounds.outMimeType?.substringAfter("/")?.uppercase(Locale.ROOT) ?: "未知格式"
        ToolResultContent(
            text = "✅ 已读取图片（原 ${bounds.outWidth}×${bounds.outHeight} $format，发送 ${bitmap.width}×${bitmap.height}）：$raw\n" +
                "图片已附进本轮对话，可直接描述或分析它。",
            // 双通道：images 回显用户、modelImages 回传模型（视觉通道）
            images = listOf(uri),
            modelImages = listOf(uri),
        )
    }

    // 降采样产物落盘（internal 语义同 ImageGenTools 的 writeImageFile）
    private fun writeDownsampled(bitmap: Bitmap): File {
        if (!outDir.exists() && !outDir.mkdirs() && !outDir.exists()) error("无法创建目录 ${outDir.absolutePath}")
        val suffix = String.format(Locale.ROOT, "%04x", (0..0xFFFF).random())
        val file = File(outDir, "read_${System.currentTimeMillis()}_$suffix.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        return file
    }

    private suspend fun resolveMediaReference(raw: String): File? {
        if (!raw.startsWith(LibraryImageReferencePrefix)) return null
        return media?.localCopy(raw)?.takeIf { it.isFile }
            ?: generatedArtifacts[raw]?.takeIf { it.isFile }
    }

    companion object {
        const val TOOL_NAME = "read_image"
        const val MAX_EDGE = 2048
        const val JPEG_QUALITY = 90
        private val generatedArtifacts = ConcurrentHashMap<String, File>()

        internal fun registerGeneratedArtifact(reference: String, file: File) {
            if (reference.startsWith(LibraryImageReferencePrefix) && file.isFile) {
                generatedArtifacts[reference] = file
            }
        }
    }
}

// 降采样步长（2 的幂，纯函数 JVM 可测）：解码时粗降采样，剩余余量由 createScaledBitmap 精确收口。
internal fun sampleSizeFor(width: Int, height: Int, maxEdge: Int): Int {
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