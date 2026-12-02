package com.mine.mio.core.repository.android

import android.content.Context
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.mine.mio.core.repository.generation.VideoFileInspector
import com.mine.mio.core.repository.generation.VideoMetadata
import com.mine.mio.core.repository.generation.verifyMp4Boxes
import com.mine.mio.core.repository.util.ImageBoundsDecoder
import com.mine.mio.core.repository.util.MediaContentReader
import com.mine.mio.core.repository.util.ProbedImageBounds
import java.io.File

// Android 平台媒体探测与 content:// 读取适配。
internal fun androidMediaContentReader(context: Context): MediaContentReader = MediaContentReader { uri ->
    context.contentResolver.openInputStream(Uri.parse(uri))
}

internal val androidImageBoundsDecoder: ImageBoundsDecoder = ImageBoundsDecoder { file: File ->
    val opts = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        runCatching { BitmapFactory.decodeFile(file.path, this) }
    }
    if (opts.outWidth <= 0 || opts.outHeight <= 0) return@ImageBoundsDecoder null
    val orientation = runCatching {
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val swapped = orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
        orientation == ExifInterface.ORIENTATION_TRANSVERSE ||
        orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
        orientation == ExifInterface.ORIENTATION_ROTATE_270
    ProbedImageBounds(opts.outWidth, opts.outHeight, opts.outMimeType, swapped)
}

internal val androidVideoFileInspector: VideoFileInspector = VideoFileInspector { file: File ->
    verifyMp4Boxes(file)
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.path)
        val format = (0 until extractor.trackCount).map(extractor::getTrackFormat)
            .first { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
        VideoMetadata(
            format.getLong(MediaFormat.KEY_DURATION) / 1000,
            format.getInteger(MediaFormat.KEY_WIDTH),
            format.getInteger(MediaFormat.KEY_HEIGHT),
        ).also { require(it.durationMs > 0 && it.width > 0 && it.height > 0) }
    } finally {
        extractor.release()
    }
}
