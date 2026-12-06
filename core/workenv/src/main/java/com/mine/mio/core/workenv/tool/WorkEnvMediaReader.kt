package com.mine.mio.core.workenv.tool

import com.mine.mio.core.domain.attachment.ImageBytes
import com.mine.mio.core.domain.attachment.filekind.FileClassifier
import com.mine.mio.core.domain.attachment.filekind.FileFormats
import com.mine.mio.core.domain.attachment.filekind.FileKind
import com.mine.mio.core.domain.repository.LibraryImageReferencePrefix
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ModelMediaCapabilities
import com.mine.mio.core.model.PromptVideo
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.workenv.tool.WorkEnvToolContext.Companion.err
import kotlinx.coroutines.CancellationException
import java.io.File
import java.util.Locale

// 工作环境多模态文件读取器（供 workenv_read_file 复用，取代原独立 read_image 工具）：
// - 图片（本地文件或 mio-image:// 图库引用）：校验当前模型是否开启读图，未开启则优雅报错不抛异常；
// - 视频（本地 MP4 ≤4MB）：校验当前模型是否开启读视频及格式/体积上限，不满足则优雅报错；
// - 音频/PDF/办公文档/压缩包/其他二进制：明确说明当前通道不支持直接读取并给出可行替代提示，绝不崩溃或中断回合。
internal object WorkEnvMediaReader {

    // 与 core:network ChatRequestMedia.MaxInlineVideoBytes（4MB）保持一致，防止超限静默丢弃或请求失败
    const val MAX_INLINE_VIDEO_BYTES: Long = 4L * 1024L * 1024L

    fun isLibraryImageRef(path: String): Boolean = path.startsWith(LibraryImageReferencePrefix)

    suspend fun readLibraryImage(
        ctx: WorkEnvToolContext,
        rawRef: String,
        call: ToolCallContext,
    ): ToolResultContent {
        checkImageCapability(call.mediaCapabilities, rawRef)?.let { return it }
        val file = ctx.media?.localCopy(rawRef)?.takeIf { it.isFile }
            ?: return err("未找到图库图片引用：$rawRef")
        return readImageFile(ctx, file, rawRef, existingLibraryRef = rawRef)
    }

    suspend fun readNonText(
        ctx: WorkEnvToolContext,
        file: File,
        displayPath: String,
        classification: FileClassifier.Classification,
        call: ToolCallContext,
    ): ToolResultContent = when (classification.kind) {
        FileKind.Image -> {
            checkImageCapability(call.mediaCapabilities, displayPath)
                ?: readImageFile(ctx, file, displayPath, existingLibraryRef = null)
        }
        FileKind.Video -> readVideoFile(file, displayPath, classification.mime, call.mediaCapabilities)
        FileKind.Audio -> err(
            "无法直接读取音频文件（$displayPath，${FileFormats.fmtBytes(file.length())}）：" +
                "当前模型对话通道暂不支持直接传输音频附件，请先用脚本或语音转写工具转为文本后再读取。",
        )
        else -> err(
            "不是文本文件（${classification.kind.label}，${FileFormats.fmtBytes(file.length())}）: $displayPath" +
                "——当前通道不支持直接读取此类二进制文件，可先用脚本提取文本后再读取。",
        )
    }

    private fun checkImageCapability(cap: ModelMediaCapabilities?, displayPath: String): ToolResultContent? {
        if (cap == null || cap.supportsImageInput) return null
        val modelTag = cap.modelDisplayName.takeIf { it.isNotBlank() }?.let { "「$it」" }.orEmpty()
        return err(
            "无法读取图片（$displayPath）：当前模型$modelTag 未开启图片输入（读图）能力，无法将图片传给模型。" +
                "请切换支持视觉的模型或在模型设置中开启图片输入后再试。",
        )
    }

    private suspend fun readImageFile(
        ctx: WorkEnvToolContext,
        file: File,
        displayPath: String,
        existingLibraryRef: String?,
    ): ToolResultContent {
        val bounds = try {
            ctx.mediaCodec.probeImage(file)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            return err("探测图片失败（$displayPath）：${e.message ?: e.javaClass.simpleName}")
        }
        if (bounds == null || bounds.width <= 0 || bounds.height <= 0) {
            return err("无法解码为图片（文件损坏或格式不支持）：$displayPath")
        }
        val media = ctx.media
        val uri = if (media != null) {
            existingLibraryRef ?: try {
                val name = if (media.ownsLocalImage(file)) "" else file.name
                media.importImage(ImageBytes { out -> file.inputStream().use { it.copyTo(out) } }, name)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                return err("图片入库失败（$displayPath）：${e.message ?: e.javaClass.simpleName}")
            }
        } else {
            "file://${file.toURI().rawPath}"
        }
        val format = bounds.mimeType?.substringAfter("/")?.uppercase(Locale.ROOT) ?: "未知格式"
        return ToolResultContent(
            text = "✅ 已读取图片（${bounds.width}×${bounds.height} $format，引用：$uri）：$displayPath\n" +
                "图片已附进本轮对话，可直接描述或分析它。",
            images = listOf(uri),
            modelImages = listOf(uri),
        )
    }

    private fun readVideoFile(
        file: File,
        displayPath: String,
        mime: String,
        cap: ModelMediaCapabilities?,
    ): ToolResultContent {
        if (cap != null && !cap.supportsVideoInput) {
            val modelTag = cap.modelDisplayName.takeIf { it.isNotBlank() }?.let { "「$it」" }.orEmpty()
            return err(
                "无法读取视频（$displayPath）：当前模型$modelTag 未开启视频输入（读视频）能力，无法将视频传给模型。" +
                    "请切换支持视频输入的模型或在模型设置中开启视频输入后再试。",
            )
        }
        val effectiveMime = if (mime.equals("video/mp4", ignoreCase = true) ||
            file.extension.equals("mp4", ignoreCase = true)
        ) "video/mp4" else mime
        if (effectiveMime != "video/mp4") {
            return err(
                "无法读取视频（$displayPath，$effectiveMime）：当前视频输入通道仅支持 MP4（video/mp4）格式，无法直接传输给模型。",
            )
        }
        val size = file.length()
        if (size <= 0L) {
            return err("无法读取视频（$displayPath）：文件为空。")
        }
        if (size > MAX_INLINE_VIDEO_BYTES) {
            return err(
                "无法读取视频（$displayPath，${FileFormats.fmtBytes(size)}）：超过当前内联视频传输上限（4MB），" +
                    "无法直接传给模型；可先压缩体积或抽帧为图片后再用 workenv_read_file 读取。",
            )
        }
        val canonicalUri = "file://${file.canonicalPath}"
        return ToolResultContent(
            text = "✅ 已读取视频（${FileFormats.fmtBytes(size)} MP4）：$displayPath\n" +
                "视频已附进本轮对话，可直接描述或分析它。",
            modelVideos = listOf(PromptVideo(url = canonicalUri, mime = "video/mp4")),
        )
    }
}
