package com.mine.mio.feature.pets.pack

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.mine.mio.core.pets.pack.LoadedPetClip
import com.mine.mio.core.pets.pack.LoadedPetPack
import com.mine.mio.core.pets.pack.PetClipId
import com.mine.mio.core.pets.pack.PetClipSpec
import com.mine.mio.core.pets.pack.PetContentInsets
import com.mine.mio.core.pets.pack.PetFrame
import com.mine.mio.core.pets.pack.PetPackEntry
import com.mine.mio.core.pets.pack.PetPackManifest
import com.mine.mio.core.pets.pack.PetRect
import java.io.File
import kotlin.math.max

internal fun verifyPackImages(packDir: File, manifest: PetPackManifest) {
    val seen = mutableSetOf<String>()
    manifest.clips.values.forEach { spec ->
        val files = when (spec) {
            is PetClipSpec.SpriteSheet -> listOf(spec.file)
            is PetClipSpec.Frames -> spec.files
        }
        files.forEach { relative ->
            if (!seen.add(relative)) return@forEach
            val file = File(packDir, relative)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "图片无法解码: $relative" }
            require(bounds.outWidth <= MaxImageEdgePx && bounds.outHeight <= MaxImageEdgePx) {
                "图片尺寸超过 ${MaxImageEdgePx}px 上限: $relative"
            }
        }
    }
}

internal fun decodeExternalPetPack(
    manifestFile: File,
    manifest: PetPackManifest,
    entry: PetPackEntry,
    targetEdgePx: Int,
): LoadedPetPack<Bitmap> {
    val packDir = manifestFile.parentFile ?: error("动画包目录无效")
    val bitmapCache = LinkedHashMap<String, Bitmap>()
    val clips = LinkedHashMap<PetClipId, LoadedPetClip<Bitmap>>()

    try {
        manifest.clips.forEach { (clipId, spec) ->
            when (spec) {
                is PetClipSpec.SpriteSheet -> {
                    val key = "${spec.file}#${spec.cols}x${spec.rows}"
                    val sheet = bitmapCache.getOrPut(key) {
                        decodeSampledBitmap(File(packDir, spec.file), targetEdgePx * spec.cols, targetEdgePx * spec.rows)
                    }
                    val cellW = (sheet.width / spec.cols).coerceAtLeast(1)
                    val cellH = (sheet.height / spec.rows).coerceAtLeast(1)
                    val frames = List(spec.frames) { index ->
                        val col = index % spec.cols
                        val row = (spec.startRow + index / spec.cols).coerceIn(0, spec.rows - 1)
                        PetFrame(sheet, PetRect(col * cellW, row * cellH, (col + 1) * cellW, (row + 1) * cellH))
                    }
                    clips[clipId] = LoadedPetClip(clipId, frames, spec.fps, spec.loop)
                }
                is PetClipSpec.Frames -> {
                    val frames = spec.files.map { rel ->
                        val bmp = bitmapCache.getOrPut(rel) {
                            decodeSampledBitmap(File(packDir, rel), targetEdgePx, targetEdgePx)
                        }
                        PetFrame(bmp, PetRect(0, 0, bmp.width, bmp.height))
                    }
                    clips[clipId] = LoadedPetClip(clipId, frames, spec.fps, spec.loop)
                }
            }
        }
        val owned = bitmapCache.values.toList()
        val contentInsets = measureContentInsets(clips[PetClipId.Idle]?.frames?.firstOrNull())
        return LoadedPetPack(
            entry = entry,
            frameWidth = manifest.frameWidth,
            frameHeight = manifest.frameHeight,
            anchor = manifest.anchor,
            defaultFacing = manifest.defaultFacing,
            clips = clips,
            lines = manifest.lines,
            contentInsets = contentInsets,
            onRecycle = { owned.forEach { if (!it.isRecycled) it.recycle() } },
        )
    } catch (t: Throwable) {
        bitmapCache.values.forEach { if (!it.isRecycled) it.recycle() }
        throw t
    }
}

private fun decodeSampledBitmap(file: File, maxWidth: Int, maxHeight: Int): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法读取图片: ${file.name}" }
    var sample = 1
    val targetW = max(maxWidth, MinDecodeEdgePx)
    val targetH = max(maxHeight, MinDecodeEdgePx)
    while ((bounds.outWidth / (sample * 2)) >= targetW && (bounds.outHeight / (sample * 2)) >= targetH) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return BitmapFactory.decodeFile(file.absolutePath, opts) ?: error("无法解码图片: ${file.name}")
}

internal fun measureContentInsets(frame: PetFrame<Bitmap>?): PetContentInsets {
    val bmp = frame?.image ?: return PetContentInsets()
    if (bmp.isRecycled) return PetContentInsets()
    val r = frame.srcRect
    val left = r.left.coerceIn(0, bmp.width)
    val top = r.top.coerceIn(0, bmp.height)
    val w = (r.right.coerceIn(left, bmp.width) - left)
    val h = (r.bottom.coerceIn(top, bmp.height) - top)
    if (w <= 2 || h <= 2) return PetContentInsets()

    val row = IntArray(w)
    var minX = w
    var maxX = -1
    var minY = h
    var maxY = -1
    var y = 0
    while (y < h) {
        bmp.getPixels(row, 0, w, left, top + y, w, 1)
        var x = 0
        while (x < w) {
            if ((row[x] ushr 24) >= VisibleAlphaThreshold) {
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
            x += 2
        }
        y += 2
    }
    if (maxX < minX || maxY < minY) return PetContentInsets()
    val rawLeft = (minX.toFloat() / w).coerceIn(0f, MaxMeasuredInset)
    val rawRight = ((w - 1 - maxX).toFloat() / w).coerceIn(0f, MaxMeasuredInset)
    val side = minOf(rawLeft, rawRight)
    val insetTop = (minY.toFloat() / h).coerceIn(0f, MaxMeasuredInset)
    val insetBottom = ((h - 1 - maxY).toFloat() / h).coerceIn(0f, MaxMeasuredInset)
    return PetContentInsets(left = side, top = insetTop, right = side, bottom = insetBottom)
}

private const val MaxImageEdgePx = 4096
private const val MinDecodeEdgePx = 192
private const val VisibleAlphaThreshold = 24
private const val MaxMeasuredInset = 0.42f
