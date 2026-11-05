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

// 涌动旋转周期：3 秒一圈匀速
private const val SurgeRotationMillis = 3000

// 预览头像直径（与消息头部 HeaderAvatarSize 32dp 一致）
private val PreviewAvatarSize = 32.dp

// 头像涌动形状：生成中用 Material 3 Expressive Cookie6Sided 六瓣花边以 3 秒一圈匀速旋转，非生成时静态 CircleShape。
// 是否涌动由上游把「头像涌动」开关与流式态合取后传入；transition 常驻组合只切返回值，不涌时零 UI 成本。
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
