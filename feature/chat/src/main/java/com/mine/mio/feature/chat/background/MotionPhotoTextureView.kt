package com.mine.mio.feature.chat.background

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.util.Log
import android.view.Surface
import android.view.TextureView
import com.mine.mio.core.mediaview.MotionPhotoVideo
import java.io.FileInputStream
import java.io.IOException

private const val Tag = "MotionPhotoBackground"

internal class MotionPhotoTextureView(
    context: Context,
    private val path: String,
    private val video: MotionPhotoVideo,
    private val onFrameVisible: (Boolean) -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private var player: MediaPlayer? = null
    private var output: Surface? = null
    private var videoWidth = 0
    private var videoHeight = 0
    private val crop = Matrix()

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        try {
            prepare(texture)
        } catch (error: IOException) {
            showCover(error)
        } catch (error: RuntimeException) {
            showCover(error)
        }
    }

    private fun prepare(texture: SurfaceTexture) {
        val surface = Surface(texture).also { output = it }
        val media = MediaPlayer().also { player = it }
        media.setSurface(surface)
        media.setOnVideoSizeChangedListener { _, width, height -> setVideoSize(width, height) }
        media.setOnPreparedListener { prepared ->
            try {
                if (prepared !== player) return@setOnPreparedListener
                if (prepared.trackInfo.none { it.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_VIDEO }) {
                    release()
                } else {
                    setVideoSize(prepared.videoWidth, prepared.videoHeight)
                    prepared.isLooping = true
                    prepared.setVolume(0f, 0f)
                    prepared.start()
                }
            } catch (error: RuntimeException) {
                showCover(error)
            }
        }
        media.setOnInfoListener { _, event, _ ->
            (event == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START).also { if (it) onFrameVisible(true) }
        }
        media.setOnErrorListener { _, what, extra ->
            Log.w(Tag, "Embedded video error ($what, $extra)")
            release()
            true
        }
        FileInputStream(path).use { media.setDataSource(it.fd, video.offset, video.length) }
        media.prepareAsync()
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        updateCrop(width, height)
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        release()
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

    fun release() {
        player?.release()
        player = null
        output?.release()
        output = null
        onFrameVisible(false)
    }

    private fun showCover(error: Exception) {
        Log.w(Tag, "Unable to prepare embedded video", error)
        release()
    }

    private fun setVideoSize(width: Int, height: Int) {
        videoWidth = width
        videoHeight = height
        updateCrop(this.width, this.height)
    }

    private fun updateCrop(width: Int, height: Int) {
        if (width <= 0 || height <= 0 || videoWidth <= 0 || videoHeight <= 0) return
        val scale = maxOf(width.toFloat() / videoWidth, height.toFloat() / videoHeight)
        crop.setScale(videoWidth * scale / width, videoHeight * scale / height, width / 2f, height / 2f)
        setTransform(crop)
    }
}
