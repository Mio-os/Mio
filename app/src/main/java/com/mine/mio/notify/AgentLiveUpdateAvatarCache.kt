package com.mine.mio.notify

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.util.LruCache
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// 通知助手头像异步解码与圆形裁切 LRU 缓存：零主线程阻塞，首次就绪回调触发流体云轻刷。
internal class AgentLiveUpdateAvatarCache(
    private val scope: CoroutineScope,
    private val onLoaded: () -> Unit,
) {
    private val cache = LruCache<String, Bitmap>(CACHE_SIZE)
    private val missing = ConcurrentHashMap.newKeySet<String>()
    private val loading = ConcurrentHashMap.newKeySet<String>()

    fun resolve(path: String): Bitmap? {
        if (path.isBlank() || path in missing) return null
        cache.get(path)?.let { return it }
        if (loading.add(path)) {
            scope.launch(Dispatchers.IO) {
                try {
                    val decoded = decodeCircular(path)
                    if (decoded != null) {
                        cache.put(path, decoded)
                        onLoaded()
                    } else {
                        missing.add(path)
                    }
                } finally {
                    loading.remove(path)
                }
            }
        }
        return null
    }

    private fun decodeCircular(rawPath: String): Bitmap? {
        val filePath = when {
            rawPath.startsWith("file://") -> rawPath.toUri().path ?: return null
            rawPath.startsWith("/") -> rawPath
            else -> return null
        }
        val file = File(filePath)
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(filePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= AVATAR_SIZE_PX && bounds.outHeight / (sample * 2) >= AVATAR_SIZE_PX) {
            sample *= 2
        }
        val raw = BitmapFactory.decodeFile(
            filePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        return cropCircle(raw, AVATAR_SIZE_PX).also { if (it !== raw) raw.recycle() }
    }

    private fun cropCircle(source: Bitmap, size: Int): Bitmap {
        val out = createBitmap(size, size)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = size / 2f
        canvas.drawCircle(radius, radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val minEdge = minOf(source.width, source.height)
        val left = (source.width - minEdge) / 2
        val top = (source.height - minEdge) / 2
        canvas.drawBitmap(source, Rect(left, top, left + minEdge, top + minEdge), Rect(0, 0, size, size), paint)
        return out
    }

    private companion object {
        const val CACHE_SIZE = 16
        const val AVATAR_SIZE_PX = 96
    }
}
