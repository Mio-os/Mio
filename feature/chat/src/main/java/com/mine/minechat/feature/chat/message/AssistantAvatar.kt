package com.mine.minechat.feature.chat.message

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlin.math.roundToInt

// 涌动旋转周期：3 秒一圈匀速（对齐 MR AvatarShape）
private const val SurgeRotationMillis = 3000

// 预览头像直径（与消息头部 HeaderAvatarSize 32dp 一致）
private val PreviewAvatarSize = 32.dp

/**
 * 头像涌动形状（对齐 MR ui/hooks/AvatarShape.rememberAvatarShape **原样结构**）：
 * 生成中（[animating]=true）头像轮廓用 Material 3 Expressive 的 Cookie6Sided
 * 六瓣花边形状，以 3 秒一圈匀速旋转（「气泡涌动」效果）；非生成时静态 CircleShape。
 * 是否真涌由上游把「消息生成头像涌动」开关（设置·视觉·特效，默认开）与流式态合取后传入。
 *
 * ⚠ 重点教训（2026-09-21 花边定格事故）：transition **无条件常驻组合、只切返回值**（MR 原样结构）；
 * animating=false 时无人读角度值、不触发逐帧重组，动画空转零 UI 成本。
 * 但「回圆」不只靠这次参数重组上屏——埋点实证完成瞬间四层重组全到 circle=true 而屏上仍定格花边：
 * 真根因在渲染层（item 缓存绘制下纯 clip outline 变更不触发重绘，详见 [MessageHeader] 的
 * AssistantHeaderAvatar KDoc），回圆的上屏保证由调用处 `key(surging)` 整体重建节点兜底。
 */
@Composable
fun rememberAvatarSurgeShape(animating: Boolean): Shape {
    val transition = rememberInfiniteTransition(label = "avatarSurge")
    val rotateAngle = transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = SurgeRotationMillis, easing = LinearEasing),
        ),
        label = "avatarSurgeAngle",
    )
    return if (animating) {
        MaterialShapes.Cookie6Sided.toShape(rotateAngle.value.roundToInt())
    } else {
        CircleShape
    }
}

@Preview(showBackground = true)
@Composable
private fun AvatarSurgeShapePreview() {
    MineChatTheme {
        val shape = rememberAvatarSurgeShape(animating = true)
        Box(
            modifier = Modifier
                .size(PreviewAvatarSize)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceBright),
        )
    }
}
