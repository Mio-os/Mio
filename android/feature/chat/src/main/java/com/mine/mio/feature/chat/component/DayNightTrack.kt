package com.mine.mio.feature.chat.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.dataGradientTrackSurface
import com.mine.mio.core.designsystem.theme.style.dataTrackSurface
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlin.math.abs

// 昼夜轨道/滑块尺寸（私有集中）：滑块下挂随行小时间（8sp），轨道区加高到 46dp 装下它；其余为用户已拍数值，勿动
private val TrackHeight = 6.dp
private val TrackGap = 16.dp              // 滑块两侧轨道让位
private val ThumbSize = 32.dp
private val ThumbIconSize = 22.dp
private val ThumbTextGap = 2.dp           // 滑块底 → 随行小时间
private val ThumbTextLine = 12.dp         // 8sp 文字行框（含字体缩放余量）
private val ThumbZoneHeight = ThumbSize + ThumbTextGap + ThumbTextLine // 轨道区总高 46dp
private val SegmentTopOffset = (ThumbSize - TrackHeight) / 2           // 轨条对滑块垂直居中
private val ThumbTimeFontSize = 8.sp

private const val FirstRunMillis = 1800   // 首次入场滑块动画
private const val ThumbAnimMillis = 1000  // 每 tick 滑块补间
private const val SnapThreshold = 0.5f    // 进度跳变超过它 = 跨段/重开 → 瞬移不回放
private const val IconSwapMillis = 450    // 日月图标切换
private const val BreathHalfMillis = 2000 // 呼吸光晕单程

private val EaseOutCubic = CubicBezierEasing(0.33f, 1f, 0.68f, 1f)
private val IconPopEasing = CubicBezierEasing(0.34f, 1.4f, 0.64f, 1f) // 回弹 bezier

private val ThumbTimeTextStyle = TextStyle(
    fontSize = ThumbTimeFontSize,
    fontWeight = FontWeight.Normal,
    fontFeatureSettings = "tnum", // 等宽数字：随行小字跳分不抖
)

// 轨道/滑块配色 alpha（走主题令牌：左亮段 primary 渐变、右暗段 onSurface、呼吸光晕/日月图标 primary）
private const val TrackLeftStartAlpha = 0.35f
private const val TrackLeftEndAlpha = 0.92f
private const val TrackRightAlpha = 0.12f
private const val ThumbGlowAlpha = 0.25f

// 昼夜轨道 + 滑块 + 随行当前时间（DayNightClock 的渲染主体）：左亮段随滑块伸缩、右暗段补齐，滑块两侧各留缺口；
// 当前时间 8sp 小字挂滑块正下方随行、钳制在轨内；段内进度 1s 补间，跨段超 SnapThreshold 瞬移不倒放
@Composable
internal fun DayTrack(
    progress: Float,
    isNight: Boolean,
    active: Boolean,
    nowText: String,
    modifier: Modifier = Modifier,
) {
    val thumb = remember { Animatable(0f) }
    val firstRunSpec = mioTween<Float>(FirstRunMillis, easing = EaseOutCubic)
    val thumbAnimSpec = mioTween<Float>(ThumbAnimMillis, easing = EaseOutCubic)
    var firstRun by remember { mutableStateOf(true) }
    LaunchedEffect(progress) {
        when {
            firstRun -> {
                firstRun = false
                thumb.animateTo(progress, firstRunSpec)
            }
            abs(progress - thumb.value) > SnapThreshold -> thumb.snapTo(progress)
            else -> thumb.animateTo(progress, thumbAnimSpec)
        }
    }
    val scheme = MaterialTheme.styleColors.colorScheme
    val trackShape = MaterialTheme.mioShapes.pill
    val instant = LocalReducedMotion.current || MaterialTheme.mioMotion.paradigm == MotionParadigm.Instant
    val sharpGeometry = MaterialTheme.mioShapes.isSharpGeometry
    val leftStyle = dataGradientTrackSurface(
        colors = listOf(
            scheme.primary.copy(alpha = TrackLeftStartAlpha),
            scheme.primary.copy(alpha = TrackLeftEndAlpha),
        ),
        solidFallback = instant || sharpGeometry,
    )
    val rightStyle = dataTrackSurface(scheme.onSurface.copy(alpha = TrackRightAlpha))
    BoxWithConstraints(modifier.height(ThumbZoneHeight)) {
        val trackWidth = maxWidth
        val thumbX = trackWidth * thumb.value
        Box(
            Modifier
                .align(Alignment.TopStart)
                .offset(y = SegmentTopOffset)
                .height(TrackHeight)
                .width((thumbX - TrackGap).coerceAtLeast(0.dp))
                .surface(leftStyle, trackShape),
        )
        val rightStart = (thumbX + TrackGap).coerceAtMost(trackWidth)
        Box(
            Modifier
                .align(Alignment.TopStart)
                .offset(x = rightStart, y = SegmentTopOffset)
                .height(TrackHeight)
                .width(trackWidth - rightStart)
                .surface(rightStyle, trackShape),
        )
        DayThumb(
            isNight = isNight,
            active = active,
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(x = thumbX - ThumbSize / 2),
        )
        // 随行小时间：以滑块为中心、钳制在轨道宽度内（首帧未测宽时按 0 宽近似，一帧自愈）
        DayThumbTimeText(nowText = nowText, thumbX = thumbX, trackWidth = trackWidth)
    }
}

// 随行小时间文字：BoxScope 扩展（调用位即 BoxWithConstraints 内容槽），测宽自持、钳制偏移
@Composable
private fun BoxScope.DayThumbTimeText(nowText: String, thumbX: Dp, trackWidth: Dp) {
    val scheme = MaterialTheme.styleColors.colorScheme
    var timeWidthPx by remember { mutableFloatStateOf(0f) }
    val timeWidth = with(LocalDensity.current) { timeWidthPx.toDp() }
    Text(
        text = nowText,
        style = ThumbTimeTextStyle,
        color = MaterialTheme.textColors.primary,
        modifier = Modifier
            .align(Alignment.TopStart)
            .offset(
                x = (thumbX - timeWidth / 2).coerceIn(0.dp, (trackWidth - timeWidth).coerceAtLeast(0.dp)),
                y = ThumbSize + ThumbTextGap,
            )
            .onSizeChanged { timeWidthPx = it.width.toFloat() },
    )
}

// 滑块：呼吸光晕（4s 循环，active 门控冻结）+ 日/月回弹换图标
@Composable
private fun DayThumb(
    isNight: Boolean,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val scaleState: androidx.compose.runtime.State<Float>?
    val alphaState: androidx.compose.runtime.State<Float>?
    val instant = LocalReducedMotion.current || MaterialTheme.mioMotion.paradigm == MotionParadigm.Instant
    val sharpGeometry = MaterialTheme.mioShapes.isSharpGeometry
    val allowGlow = !instant && !sharpGeometry
    val animate = active && allowGlow && LocalNavForeground.current
    if (animate) {
        val breath = rememberInfiniteTransition(label = "dayNightBreath")
        val breathSpec = infiniteRepeatable<Float>(
            animation = tween(BreathHalfMillis, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        )
        scaleState = breath.animateFloat(1f, 1.35f, breathSpec, label = "breathScale")
        alphaState = breath.animateFloat(0.85f, 0.25f, breathSpec, label = "breathAlpha")
    } else {
        scaleState = null
        alphaState = null
    }
    val glowColor = MaterialTheme.styleColors.colorScheme.primary.copy(alpha = ThumbGlowAlpha)
    val scheme = MaterialTheme.styleColors.colorScheme
    Box(modifier.size(ThumbSize)) {
        if (allowGlow) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = scaleState?.value ?: 1f
                        scaleX = s
                        scaleY = s
                        alpha = alphaState?.value ?: 0.85f
                    }
                    .drawWithCache {
                        val radius = size.minDimension / 2f
                        val centerOffset = Offset(size.width / 2f, size.height / 2f)
                        val brush = Brush.radialGradient(
                            0f to glowColor,
                            0.7f to Color.Transparent,
                            center = centerOffset,
                            radius = radius.coerceAtLeast(1f),
                        )
                        onDrawBehind {
                            drawCircle(brush = brush, radius = radius, center = centerOffset)
                        }
                    },
            )
        }
        val swapFadeSpec = mioTween<Float>(IconSwapMillis)
        val swapPopSpec = mioTween<Float>(IconSwapMillis, easing = IconPopEasing)
        val iconPack = LocalMioIconPack.current
        AnimatedContent(
            targetState = isNight,
            modifier = Modifier.align(Alignment.Center),
            transitionSpec = {
                (fadeIn(swapFadeSpec) + scaleIn(swapPopSpec, initialScale = 0.55f))
                    .togetherWith(fadeOut(swapFadeSpec) + scaleOut(swapFadeSpec, targetScale = 0.55f))
            },
            label = "dayNightIcon",
        ) { night ->
            Icon(
                imageVector = iconPack.resolve(if (night) MioIconKey.TimeMoon else MioIconKey.TimeSun),
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(ThumbIconSize),
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 300)
@Composable
private fun DayTrackPreview() {
    MioTheme {
        DayTrack(
            progress = 0.4f,
            isNight = true,
            active = false,
            nowText = "22:17",
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        )
    }
}
