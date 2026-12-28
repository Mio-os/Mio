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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.surface

// 涌动旋转周期：3 秒一圈匀速
private const val SurgeRotationMillis = 3000

// 预览头像直径（与消息头部 HeaderAvatarSize 32dp 一致）
private val PreviewAvatarSize = 32.dp

@Composable
internal fun Modifier.rotatingAvatarOutline(): Modifier {
    val cookie = MaterialShapes.Cookie6Sided.toShape()
    val instant = LocalReducedMotion.current || MaterialTheme.mioMotion.paradigm == MotionParadigm.Instant
    val animate = !instant && LocalNavForeground.current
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
    return drawWithCache {
        val outline = cookie.createOutline(size, layoutDirection, this)
        val path = Path().apply { addOutline(outline) }
        onDrawWithContent {
            val angle = rotateAngle?.value ?: 0f
            withTransform({
                if (angle != 0f) rotate(angle)
                clipPath(path)
                if (angle != 0f) rotate(-angle)
            }) { this@onDrawWithContent.drawContent() }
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
                .surface(SurfaceStyle(fill = SurfaceFill.Solid(MaterialTheme.colorScheme.surfaceBright)), RectangleShape),
        )
    }
}
