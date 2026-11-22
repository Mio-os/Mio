package com.mine.minechat.feature.pets.model

import com.arkueid.alive2d.Live2DModel
import com.mine.minechat.core.model.log.MineLog
import java.io.File
import kotlin.math.roundToInt

/**
 * Live2D 模型的最大活动包络与默认站姿本体边界。
 *
 * 两套框分离：
 * - 渲染窗口尺寸按最大活动包络开，保证大动作不被裁切；
 * - 屏幕贴边与菜单锚点按默认站姿本体框计算，避免透明动作余量形成边缘死区。
 */
internal data class PetEnvelope(
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float,
    val canvasW: Float,
    val canvasH: Float,
    val bodyMinX: Float = minX,
    val bodyMinY: Float = minY,
    val bodyMaxX: Float = maxX,
    val bodyMaxY: Float = maxY,
) {
    val width: Float get() = maxX - minX
    val height: Float get() = maxY - minY
    val centerX: Float get() = (minX + maxX) * 0.5f
    val centerY: Float get() = (minY + maxY) * 0.5f
    val valid: Boolean get() = width > 0f && height > 0f && canvasW > 0f && canvasH > 0f

    fun solveWindow(preferredHeight: Int, padding: Float = DefaultPadding): WindowFit {
        val height = preferredHeight.coerceAtLeast(1)
        val width = (height * (this.width / this.height)).roundToInt().coerceAtLeast(1)
        val fitByWidth = canvasW > 1f && width < height
        val keep = 1f - padding
        val scale = if (fitByWidth) keep * canvasW / this.width else keep * canvasH / this.height
        val divisor = if (fitByWidth) canvasW else canvasH
        val offsetX = -2f * centerX * scale / divisor
        val offsetY = -2f * centerY * scale / divisor

        val baseScale = 2f / divisor
        val projScaleX = if (fitByWidth) 1f else height.toFloat() / width.toFloat()
        val projScaleY = if (fitByWidth) width.toFloat() / height.toFloat() else 1f
        fun modelXToPx(mx: Float): Int {
            val ndcX = projScaleX * (mx * baseScale * scale + offsetX)
            return ((ndcX + 1f) * 0.5f * width).roundToInt().coerceIn(0, width)
        }
        fun modelYToPx(my: Float): Int {
            val ndcY = projScaleY * (my * baseScale * scale + offsetY)
            return ((1f - ndcY) * 0.5f * height).roundToInt().coerceIn(0, height)
        }

        val left = modelXToPx(bodyMinX)
        val right = modelXToPx(bodyMaxX)
        val top = modelYToPx(bodyMaxY)
        val bottom = modelYToPx(bodyMinY)
        val body = if (right > left && bottom > top) BodyBounds(left, top, right, bottom)
        else BodyBounds.full(width, height)
        return WindowFit(width, height, scale, offsetX, offsetY, body)
    }

    data class BodyBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = (right - left).coerceAtLeast(1)
        val height: Int get() = (bottom - top).coerceAtLeast(1)

        fun clampWindowPosition(x: Int, y: Int, areaLeft: Int, areaTop: Int, areaRight: Int, areaBottom: Int): Pair<Int, Int> {
            val minX = areaLeft - left
            val maxX = areaRight - right
            val minY = areaTop - top
            val maxY = areaBottom - bottom
            val cx = if (minX <= maxX) x.coerceIn(minX, maxX) else (minX + maxX) / 2
            val cy = if (minY <= maxY) y.coerceIn(minY, maxY) else (minY + maxY) / 2
            return cx to cy
        }

        fun defaultWindowPosition(areaLeft: Int, areaTop: Int, areaRight: Int, areaBottom: Int): Pair<Int, Int> {
            val width = areaRight - areaLeft
            val height = areaBottom - areaTop
            val desiredX = areaLeft + (width - (left + right)) / 2
            val desiredY = areaTop + height / 3 - top
            return clampWindowPosition(desiredX, desiredY, areaLeft, areaTop, areaRight, areaBottom)
        }

        companion object {
            fun full(width: Int, height: Int) = BodyBounds(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
        }
    }

    data class WindowFit(
        val width: Int,
        val height: Int,
        val scale: Float,
        val offsetX: Float,
        val offsetY: Float,
        val bodyBounds: BodyBounds = BodyBounds.full(width, height),
    )

    companion object {
        private const val CacheFile = ".envelope"
        private const val CacheVersion = 2
        private const val DefaultPadding = 0.03f
        private const val ScanDt = 0.1f
        private const val ScanMaxSteps = 60
        private const val ScanMargin = 0.08f

        fun obtain(manifest: File, model: Live2DModel): PetEnvelope? {
            val dir = manifest.parentFile ?: return null
            loadCached(dir, manifest)?.let { return it }
            val scanned = scan(model) ?: return null
            saveCache(dir, scanned)
            return scanned
        }

        private fun scan(model: Live2DModel): PetEnvelope? {
            val raw = model.scanMotionEnvelope(ScanDt, ScanMaxSteps, ScanMargin) ?: return null
            if (raw.size < 6) return null
            return if (raw.size >= 10) {
                PetEnvelope(raw[0], raw[1], raw[2], raw[3], raw[4], raw[5], raw[6], raw[7], raw[8], raw[9])
            } else {
                PetEnvelope(raw[0], raw[1], raw[2], raw[3], raw[4], raw[5])
            }.takeIf { it.valid }
        }

        fun loadCached(dir: File, manifest: File): PetEnvelope? {
            val cache = File(dir, CacheFile)
            if (!cache.isFile || cache.lastModified() < manifest.lastModified()) return null
            return try {
                val lines = cache.readText().trim().lines()
                if (lines.size < 2 || lines[0].trim().toIntOrNull() != CacheVersion) return null
                val values = lines[1].trim().split(Regex("\\s+")).map(String::toFloat)
                if (values.size < 10) return null
                PetEnvelope(
                    values[0], values[1], values[2], values[3], values[4],
                    values[5], values[6], values[7], values[8], values[9],
                ).takeIf { it.valid }
            } catch (e: Exception) {
                MineLog.w("Pets", "包络缓存无效，重新计算", e)
                null
            }
        }

        fun saveCache(dir: File, env: PetEnvelope) {
            try {
                val content = "$CacheVersion\n" +
                    "${env.minX} ${env.minY} ${env.maxX} ${env.maxY} ${env.canvasW} ${env.canvasH} " +
                    "${env.bodyMinX} ${env.bodyMinY} ${env.bodyMaxX} ${env.bodyMaxY}\n"
                writeTextAtomically(File(dir, CacheFile), content)
            } catch (e: Exception) {
                MineLog.w("Pets", "包络缓存写入失败", e)
            }
        }
    }
}

internal fun writeTextAtomically(target: File, content: String) {
    val parent = target.parentFile ?: return
    val tmp = File(parent, ".${target.name}.tmp")
    tmp.writeText(content)
    if (!tmp.renameTo(target)) {
        target.writeText(content)
        tmp.delete()
    }
}
