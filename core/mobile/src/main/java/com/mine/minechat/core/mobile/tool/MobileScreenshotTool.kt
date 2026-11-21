package com.mine.minechat.core.mobile.tool

import android.graphics.Bitmap
import com.mine.minechat.core.domain.tool.MOBILE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.mobile.MobileCapture
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.Locale

// 视觉通道（M2 T2.1）：截屏 → 等比降采样 → JPEG 落 cacheDir → modelImages 回传（模型真正看到屏幕）。
// Canvas/游戏等无障碍树不可见界面的唯一感知手段：看图找目标 → 坐标换算 → mobile_tap。
class MobileScreenshotTool(
    private val capture: MobileCapture,
    private val shotDir: File,
) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_screenshot",
        description = "截取当前屏幕并作为图片附进对话给你看（视觉通道，需先在 Mobile use 设置页授权）。" +
            "适用于无障碍树看不到的内容（Canvas/游戏/图片）：看图找目标，再用 mobile_tap 点击。" +
            "图片为屏幕等比缩放（最长边 ≤$MAX_EDGE px）；点击坐标按返回文本里的换算式从图片坐标换算回屏幕原始尺寸。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        if (!capture.ready.value) {
            return mobileErr("视觉通道未授权：请到 本地工具 → Mobile use 工具 → 右上角设置 → 视觉通道 → 去授权")
        }
        return withContext(Dispatchers.IO) {
            val raw = capture.capture()
                ?: return@withContext mobileErr("截图失败（屏幕可能被安全策略保护，或系统未渲染出画面）")
            // 先取帧后读屏：capture 内部已按当前旋转刷新尺寸，换算基准与帧同拍
            val screen = capture.screen()
                ?: return@withContext mobileErr("视觉通道未就绪，稍等后重试")
            val scaled = downscale(raw)
            val file = runCatching { writeJpeg(scaled) }
                .getOrElse { return@withContext mobileErr("截图落盘失败：${it.message}") }
            val uri = "file://" + file.absolutePath
            ToolResultContent(
                text = "✅ 已截图（屏幕 ${screen.first}×${screen.second}，图片 ${scaled.width}×${scaled.height}）：$uri\n" +
                    "坐标换算：x_tap = x_img × ${screen.first} ÷ ${scaled.width}，" +
                    "y_tap = y_img × ${screen.second} ÷ ${scaled.height}（x_img/y_img = 你在图上看到的位置）",
                // 双通道：images 回显用户、modelImages 回传模型（视觉通道，同 read_image 口径）
                images = listOf(uri),
                modelImages = listOf(uri),
            )
        }
    }

    private fun downscale(bitmap: Bitmap): Bitmap {
        val longEdge = maxOf(bitmap.width, bitmap.height)
        if (longEdge <= MAX_EDGE) return bitmap
        val scale = MAX_EDGE.toFloat() / longEdge
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    }

    private fun writeJpeg(bitmap: Bitmap): File {
        if (!shotDir.exists() && !shotDir.mkdirs() && !shotDir.exists()) {
            error("无法创建目录 ${shotDir.absolutePath}")
        }
        val suffix = String.format(Locale.ROOT, "%04x", (0..0xFFFF).random())
        val file = File(shotDir, "shot_${System.currentTimeMillis()}_$suffix.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        return file
    }

    companion object {
        const val MAX_EDGE = 1568
        const val JPEG_QUALITY = 85
    }
}
