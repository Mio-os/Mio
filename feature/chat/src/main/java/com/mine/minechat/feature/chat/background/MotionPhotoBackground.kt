package com.mine.minechat.feature.chat.background

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.mine.minechat.core.mediaview.MotionPhotoVideo
import com.mine.minechat.core.mediaview.readMotionPhotoVideo
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun isLocalJpegBackground(path: String): Boolean {
    val extension = path.substringAfterLast('.', "")
    return path.startsWith('/') && (extension.equals("jpg", ignoreCase = true) ||
        extension.equals("jpeg", ignoreCase = true))
}

@Composable
internal fun MotionPhotoBackground(path: String, cover: @Composable () -> Unit) {
    val video = key(path) {
        val result by produceState<MotionPhotoVideo?>(null) {
            value = withContext(Dispatchers.IO) { readMotionPhotoVideo(File(path)) }
        }
        result
    }
    val hasFrame = video != null && MotionPhotoVideoLayer(path, video)
    if (!hasFrame) cover()
}

@Composable
private fun MotionPhotoVideoLayer(path: String, video: MotionPhotoVideo): Boolean {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (lifecycle != Lifecycle.State.RESUMED) return false

    return key(path, video) {
        var hasFrame by remember { mutableStateOf(false) }
        AndroidView(
            factory = { MotionPhotoTextureView(it, path, video) { hasFrame = it } },
            modifier = Modifier.fillMaxSize(),
            onRelease = MotionPhotoTextureView::release,
        )
        hasFrame
    }
}
