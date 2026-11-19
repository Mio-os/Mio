package com.mine.minechat.core.mediaview

import android.media.MediaMetadataRetriever
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun MediaVideoPreview(file: File, close: () -> Unit) {
    var failed by remember(file) { mutableStateOf(false) }
    Dialog(onDismissRequest = close) {
        Column {
            if (failed) Text("无法播放本地视频") else AndroidView(factory = { context -> VideoView(context).apply {
                setMediaController(MediaController(context).also { it.setAnchorView(this) })
                setOnErrorListener { _, _, _ -> failed = true; true }
                setVideoPath(file.path)
                setOnPreparedListener { start() }
            } }, onRelease = { it.stopPlayback() }, modifier = Modifier.fillMaxWidth().aspectRatio(1f))
            TextButton(onClick = close) { Text("关闭") }
        }
    }
}

@Composable
fun VideoThumbnail(file: File, modifier: Modifier = Modifier) {
    val cache = LocalContext.current.cacheDir
    val bitmap by produceState<android.graphics.Bitmap?>(null, file.path) {
        value = withContext(Dispatchers.IO) {
            val cover = cache.resolve("video-covers/${file.nameWithoutExtension}.jpg")
            android.graphics.BitmapFactory.decodeFile(cover.path) ?: runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.path)
                    (if (android.os.Build.VERSION.SDK_INT >= 27) retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 135)
                    else retriever.getFrameAtTime(0))?.also { frame ->
                        cover.parentFile!!.mkdirs()
                        cover.outputStream().use { frame.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
                    }
                } finally { retriever.release() }
            }.getOrNull()
        }
    }
    bitmap?.let { Image(it.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop) }
}
