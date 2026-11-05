package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.IntOffset

// 页签内容切换动效词汇表：动效住公共层、页面按语义只传枚举值。
// Slide = 默认（方向随页签字号增减）；SharedAxisX = Material 含蓄版；FadeThrough/Fade = 无方向/最轻；None = 瞬切
enum class TabContentTransition {
    Slide,
    SharedAxisX,
    FadeThrough,
    Fade,
    None,
}

// Fade Through：出 90ms + 空档 15ms + 入 210ms（Material 规范原值）
private const val FadeThroughOutMillis = 90
private const val FadeThroughGapMillis = 15
private const val FadeThroughInMillis = 210
// 出场收 / 进场起的缩放系数（穿透感的 8% 尺寸差）
private const val FadeThroughScale = 0.92f

// Slide（整幅衔接推）：300ms，两屏同一条 spec
private const val SlideMillis = 300

// Shared Axis X：300ms、位移 1/4 屏
private const val SharedAxisMillis = 300
private const val SharedAxisOffsetDivisor = 4

// 纯淡入淡出：150ms
private const val FadeMillis = 150

// 按选型给出 AnimatedContent 的转场规格；页签字号参与方向判定（调用方传字号即可）
fun AnimatedContentTransitionScope<Int>.tabContentTransform(
    kind: TabContentTransition,
): ContentTransform = when (kind) {
    TabContentTransition.Slide -> slideFull()
    TabContentTransition.SharedAxisX -> sharedAxisX()
    TabContentTransition.FadeThrough -> fadeThrough()
    TabContentTransition.Fade -> fadeCross()
    TabContentTransition.None -> EnterTransition.None togetherWith ExitTransition.None
}

// 整幅衔接推：两屏同一 spec 一起平移，无空隙无淡化；
// 调用方必须给 AnimatedContent 加 clipToBounds()
private fun AnimatedContentTransitionScope<Int>.slideFull(): ContentTransform {
    // 方向 = 页签字号增减
    val dir = if (targetState >= initialState) 1 else -1
    val spec = tween<IntOffset>(SlideMillis, easing = FastOutSlowInEasing)
    return slideInHorizontally(spec) { it * dir } togetherWith
        slideOutHorizontally(spec) { -it * dir }
}

private fun AnimatedContentTransitionScope<Int>.fadeThrough(): ContentTransform {
    val inDelay = FadeThroughOutMillis + FadeThroughGapMillis
    return (
        fadeIn(tween(FadeThroughInMillis, delayMillis = inDelay)) +
            scaleIn(
                initialScale = FadeThroughScale,
                animationSpec = tween(FadeThroughInMillis, delayMillis = inDelay),
            )
        ) togetherWith (
        fadeOut(tween(FadeThroughOutMillis)) +
            scaleOut(
                targetScale = FadeThroughScale,
                animationSpec = tween(FadeThroughOutMillis),
            )
        )
}

private fun AnimatedContentTransitionScope<Int>.sharedAxisX(): ContentTransform {
    // 方向 = 序号增减
    val dir = if (targetState >= initialState) 1 else -1
    val spec = tween<IntOffset>(
        SharedAxisMillis,
        easing = FastOutSlowInEasing,
    )
    val fadeSpec = tween<Float>(SharedAxisMillis, easing = FastOutSlowInEasing)
    return (
        slideInHorizontally(spec) { it / SharedAxisOffsetDivisor * dir } + fadeIn(fadeSpec)
        ) togetherWith (
        slideOutHorizontally(spec) { -it / SharedAxisOffsetDivisor * dir } + fadeOut(fadeSpec)
        )
}

private fun fadeCross(): ContentTransform {
    val spec = tween<Float>(FadeMillis, easing = FastOutSlowInEasing)
    return fadeIn(spec) togetherWith fadeOut(spec)
}
