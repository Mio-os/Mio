package com.mine.minechat.feature.chat.attachments

import android.graphics.BitmapFactory
import android.media.ExifInterface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.feature.chat.LruMap
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class AttachmentMetadata(val sizeBytes: Long, val aspectRatio: Float?)

private val metadataCache = LruMap<String, AttachmentMetadata>(128)

// 选取入口在 IO 线程预读，附件加入输入栏时即可按最终尺寸布局。
internal fun warmAttachmentMetadata(part: ChatMessagePart) {
    part.fileUrlOrNull()?.let { readAttachmentMetadata(it, part is ChatMessagePart.Image) }
}

@Composable
internal fun rememberAttachmentMetadata(url: String, image: Boolean = false): AttachmentMetadata? {
    var metadata by remember(url) { mutableStateOf(cachedMetadata(url)) }
    LaunchedEffect(url) {
        if (metadata == null) {
            metadata = withContext(Dispatchers.IO) { readAttachmentMetadata(url, image) }
        }
    }
    return metadata
}

private fun cachedMetadata(url: String): AttachmentMetadata? =
    synchronized(metadataCache) { metadataCache[url] }

private fun readAttachmentMetadata(url: String, image: Boolean): AttachmentMetadata? {
    cachedMetadata(url)?.let { return it }
    val path = AttachmentPaths.localPathOf(url) ?: return null
    val file = File(path)
    if (!file.isFile) return null
    val metadata = AttachmentMetadata(file.length(), if (image) imageAspectRatio(file) else null)
    synchronized(metadataCache) { metadataCache[url] = metadata }
    return metadata
}

private fun imageAspectRatio(file: File): Float? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val orientation = try {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
        )
    } catch (_: IOException) {
        ExifInterface.ORIENTATION_NORMAL
    }
    return when (orientation) {
        ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_ROTATE_90,
        ExifInterface.ORIENTATION_TRANSVERSE, ExifInterface.ORIENTATION_ROTATE_270 ->
            bounds.outHeight.toFloat() / bounds.outWidth
        else -> bounds.outWidth.toFloat() / bounds.outHeight
    }
}
