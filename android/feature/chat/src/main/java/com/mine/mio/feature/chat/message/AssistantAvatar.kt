package com.mine.mio.feature.chat.message

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalEffectiveEffectPreferences
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

// 涌动旋转周期：3 秒一圈匀速
private const val SurgeRotationMillis = 3000

// 预览头像直径（与消息头部 HeaderAvatarSize 32dp 一致）
private val PreviewAvatarSize = 32.dp

// 头像涌动双重门控：同时服从有效偏好、风格包 suspendAvatarSurge 暂挂、Instant 瞬切范式与系统减动效。
@Composable
internal fun isAvatarSurgeEnabled(surging: Boolean = true): Boolean =
    surging &&
        LocalEffectiveEffectPreferences.current.avatarSurge &&
        !LocalMioStyleKit.current.suspensions.suspendAvatarSurge &&
        MaterialTheme.mioMotion.paradigm != MotionParadigm.Instant &&
        !LocalReducedMotion.current

@Composable
internal fun Modifier.rotatingAvatarOutline(): Modifier {
    if (!isAvatarSurgeEnabled()) {
        return clip(MaterialTheme.mioShapes.avatar)
    }
    val cookie = MaterialShapes.Cookie6Sided.toShape()
    val animate = LocalNavForeground.current
    val rotateAngle = if (animate) {
        val transition = rememberInfiniteTransition(label = "avatarSurge")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = SurgeRotationMillis, easing = LinearEasing),
            ),
            label = "avatarSurgeAngle",
        )
    } else {
        null
    }
    if (!animate) {
        return clip(cookie)
    }
    // 缓存六瓣曲奇 Alpha 遮罩位图（按对角线尺寸留白 + 2px 抗锯齿余量覆盖 0..360° 全角旋转，零四角漏白）：
    // 每帧以正立绘制内容 + 旋转 DstIn 贴图合成，彻底消除每帧 GPU 贝塞尔 clipPath(Path) 光栅化开销。
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val w = size.width.roundToInt().coerceAtLeast(1)
            val h = size.height.roundToInt().coerceAtLeast(1)
            val maskSize = (ceil(hypot(w.toDouble(), h.toDouble())).toInt() + 2).coerceAtLeast(maxOf(w, h) + 2)
            val padX = (maskSize - w) / 2
            val padY = (maskSize - h) / 2
            val outline = cookie.createOutline(Size(w.toFloat(), h.toFloat()), layoutDirection, this)
            val path = Path().apply { addOutline(outline) }
            val maskBitmap = ImageBitmap(maskSize, maskSize, ImageBitmapConfig.Argb8888)
            val maskCanvas = Canvas(maskBitmap)
            val maskPaint = Paint().apply {
                isAntiAlias = true
                color = Color.White // optical-color: offscreen BlendMode.DstIn alpha mask (RGB channel unused)
            }
            maskCanvas.save()
            maskCanvas.translate(padX.toFloat(), padY.toFloat())
            maskCanvas.drawPath(path, maskPaint)
            maskCanvas.restore()
            val dstOffset = IntOffset(-padX, -padY)
            val dstSize = IntSize(maskSize, maskSize)
            onDrawWithContent {
                drawContent()
                val angle = rotateAngle?.value ?: 0f
                withTransform({
                    if (angle != 0f) rotate(angle)
                }) {
                    drawImage(
                        image = maskBitmap,
                        dstOffset = dstOffset,
                        dstSize = dstSize,
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
        }
}

@Preview(showBackground = true)
@Composable
private fun AvatarSurgeShapePreview() {
    MioTheme {
        Box(
            modifier = Modifier
                .size(PreviewAvatarSize)
                .rotatingAvatarOutline()
                .surface(pageCanvasSurface(MaterialTheme.styleColors.colorScheme.surfaceBright), RectangleShape),
        )
    }
}
