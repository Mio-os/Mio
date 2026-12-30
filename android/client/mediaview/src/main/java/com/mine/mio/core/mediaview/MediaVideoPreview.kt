package com.mine.mio.core.mediaview

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MioSlider
import com.mine.mio.core.designsystem.component.MioSurfaceDialog
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.extendColors
import com.mine.mio.core.designsystem.theme.style.mediaScrimSurface
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private val VideoDialogCorner = 16.dp
private val VideoSurfaceCorner = 12.dp
private val VideoMaxHeight = 460.dp
private const val DefaultAspectRatio = 16f / 9f
private const val MinAspectRatio = 9f / 16f
private const val MaxAspectRatio = 21f / 9f
private const val ProgressTickMs = 200L

// 本地视频预览弹窗：AndroidX Media3 ExoPlayer + PlayerSurface（TextureView 适配圆角裁剪与自适应宽高比）。
@OptIn(UnstableApi::class)
@Composable
fun MediaVideoPreview(file: File, close: () -> Unit) {
    if (!LocalNavForeground.current) return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var failed by remember(file.path) { mutableStateOf(false) }
    var isPlaying by remember(file.path) { mutableStateOf(false) }
    var isEnded by remember(file.path) { mutableStateOf(false) }
    var aspectRatio by remember(file.path) { mutableFloatStateOf(DefaultAspectRatio) }
    var positionMs by remember(file.path) { mutableLongStateOf(0L) }
    var durationMs by remember(file.path) { mutableLongStateOf(0L) }
    var scrubbing by remember(file.path) { mutableStateOf(false) }

    val player = remember(file.path) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            playWhenReady = true
            prepare()
        }
    }

    DisposableEffect(player, lifecycle) {
        val playerListener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(state: Int) {
                isEnded = state == Player.STATE_ENDED
                val dur = player.duration
                if (dur > 0L) durationMs = dur
            }
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) {
                    val ratio = (size.width * size.pixelWidthHeightRatio) / size.height.toFloat()
                    aspectRatio = ratio.coerceIn(MinAspectRatio, MaxAspectRatio)
                }
            }
            override fun onPlayerError(error: PlaybackException) { failed = true }
        }
        val lifeObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        player.addListener(playerListener)
        lifecycle.addObserver(lifeObserver)
        onDispose {
            lifecycle.removeObserver(lifeObserver)
            player.removeListener(playerListener)
            player.release()
        }
    }

    LaunchedEffect(player, scrubbing) {
        while (true) {
            if (!scrubbing) {
                positionMs = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration
                if (dur > 0L) durationMs = dur
            }
            delay(ProgressTickMs)
        }
    }

    MioSurfaceDialog(
        onDismissRequest = close,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.pageSideInset),
        shape = MaterialTheme.mioShapes.shapeFor(VideoDialogCorner),
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier.padding(Dimens.spacingM),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            VideoViewport(
                player = player,
                failed = failed,
                aspectRatio = aspectRatio,
                onTogglePlay = { togglePlay(player, isEnded) },
            )
            if (!failed) {
                VideoControlsBar(
                    positionMs = positionMs,
                    durationMs = durationMs,
                    isPlaying = isPlaying,
                    isEnded = isEnded,
                    onSeek = { target ->
                        scrubbing = true
                        positionMs = target
                    },
                    onSeekFinished = {
                        player.seekTo(positionMs)
                        scrubbing = false
                    },
                    onTogglePlay = { togglePlay(player, isEnded) },
                    onClose = close,
                )
            } else {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    MioTextButton(onClick = close) { Text("关闭") }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoViewport(
    player: ExoPlayer,
    failed: Boolean,
    aspectRatio: Float,
    onTogglePlay: () -> Unit,
) {
    val viewportShape = MaterialTheme.mioShapes.shapeFor(VideoSurfaceCorner)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = VideoMaxHeight)
            .aspectRatio(aspectRatio, matchHeightConstraintsFirst = false)
            .surface(mediaScrimSurface(MaterialTheme.styleColors.colorScheme.scrim), viewportShape)
            .clip(viewportShape)
            .clickable(enabled = !failed, onClick = onTogglePlay),
        contentAlignment = Alignment.Center,
    ) {
        if (failed) {
            Text("无法播放本地视频", color = MaterialTheme.extendColors.onScrim)
        } else {
            PlayerSurface(
                player = player,
                surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun VideoControlsBar(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    isEnded: Boolean,
    onSeek: (Long) -> Unit,
    onSeekFinished: () -> Unit,
    onTogglePlay: () -> Unit,
    onClose: () -> Unit,
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val fraction = (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    Column {
        MioSlider(
            value = fraction,
            onValueChange = { onSeek((it * safeDuration).toLong()) },
            onValueChangeFinished = onSeekFinished,
            enabled = durationMs > 0L,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${formatDuration(positionMs)} / ${formatDuration(durationMs)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            MioTextButton(onClick = onTogglePlay) {
                Text(when { isEnded -> "重播"; isPlaying -> "暂停"; else -> "播放" })
            }
            MioTextButton(onClick = onClose) { Text("关闭") }
        }
    }
}

private fun togglePlay(player: ExoPlayer, isEnded: Boolean) {
    if (isEnded) {
        player.seekTo(0L)
        player.play()
    } else if (player.isPlaying) {
        player.pause()
    } else {
        player.play()
    }
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return String.format(Locale.ROOT, "%02d:%02d", totalSec / 60L, totalSec % 60L)
}

@Composable
fun VideoThumbnail(file: File, modifier: Modifier = Modifier) {
    val cache = LocalContext.current.cacheDir
    val bitmap by produceState<android.graphics.Bitmap?>(null, file.path) {
        value = withContext(Dispatchers.IO) {
            val coverKey = java.security.MessageDigest.getInstance("SHA-256")
                .digest("${file.absolutePath}|${file.lastModified()}|${file.length()}".toByteArray())
                .take(12)
                .joinToString("") { "%02x".format(it) }
            val cover = cache.resolve("video-covers/$coverKey.jpg")
            android.graphics.BitmapFactory.decodeFile(cover.path) ?: runSuspendCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.path)
                    (if (android.os.Build.VERSION.SDK_INT >= 27) {
                        retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 135)
                    } else {
                        retriever.getFrameAtTime(0)
                    })?.also { frame ->
                        cover.parentFile?.mkdirs()
                        val tmp = File(cover.parentFile, "$coverKey.${System.nanoTime()}.tmp")
                        try {
                            tmp.outputStream().use { frame.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
                            if (!tmp.renameTo(cover)) {
                                tmp.copyTo(cover, overwrite = true)
                                tmp.delete()
                            }
                        } catch (t: Throwable) {
                            tmp.delete()
                            frame.recycle()
                            throw t
                        }
                    }
                } finally {
                    retriever.release()
                }
            }.onFailure { MineLog.w("VideoThumbnail", "提取本地视频缩略图失败：${file.name}", it) }.getOrNull()
        }
    }
    bitmap?.let { Image(it.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop) }
}
