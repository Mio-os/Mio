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

/**
 * 页签内容切换动效词汇表（2026-10-23 用户令「动画是公共的，骨架直接传入一个参数就能调用」）。
 *
 * 设计：**动效本身住公共层、由页面按语义选型**——骨架只认这个枚举，不认识具体动画；
 * 页面不写任何 animation API，只传一个值。新增动效 = 加一个枚举项 + 一个 when 分支。
 *
 * 选型依据（Material Motion 两轴模型）：
 *  - [SharedAxisX]：**默认**（2026-10-23 用户令「只要是这个组件的全部左右滑」）——同级内容沿 X 轴
 *    推挽，新内容自页签序号增减的那一侧推入、旧内容向反侧退出，方向与选中指示器的位移一致；
 *  - [FadeThrough]：同级、**无方向感**内容的标准形态（旧的先缩没、空档、新的再长出）；
 *  - [Fade]：最轻，仅透明度交叉；
 *  - [None]：瞬切（性能敏感或内容本身带自己的进场动画时用）。
 *
 * 参数全部按 Material 规范取（Fade Through 90/15/210ms + 0.92 缩放；Shared Axis 300ms + 30dp 位移）。
 */
enum class TabContentTransition {
    FadeThrough,
    SharedAxisX,
    Fade,
    None,
}

// Fade Through：出 90ms + 空档 15ms + 入 210ms = 总 300ms（Material 规范原值）
private const val FadeThroughOutMillis = 90
private const val FadeThroughGapMillis = 15
private const val FadeThroughInMillis = 210
/** 出场收 / 进场起的缩放系数（穿透感来自这 8% 的尺寸差；再大会像「放大动画」）。 */
private const val FadeThroughScale = 0.92f

// Shared Axis X：300ms、位移 1/4 屏（Material 规范用 30dp，屏宽 1/4 在窄屏上等效更稳）
private const val SharedAxisMillis = 300
private const val SharedAxisOffsetDivisor = 4

// 纯淡入淡出：150ms
private const val FadeMillis = 150

/**
 * 按选型给出 [androidx.compose.animation.AnimatedContent] 的转场规格。
 * `Int` 页签字号参与方向判定（[TabContentTransition.SharedAxisX] 用**序号增减**定推挽方向，
 * 所以调用方传字号即可，不需要额外传方向）。
 */
fun AnimatedContentTransitionScope<Int>.tabContentTransform(
    kind: TabContentTransition,
): ContentTransform = when (kind) {
    TabContentTransition.FadeThrough -> fadeThrough()
    TabContentTransition.SharedAxisX -> sharedAxisX()
    TabContentTransition.Fade -> fadeCross()
    TabContentTransition.None -> EnterTransition.None togetherWith ExitTransition.None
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
    // 方向 = 序号增减（新页在右侧 ⇒ 从右推入、旧页向左退场；反向镜像）
    val dir = if (targetState >= initialState) 1 else -1
    val spec = tween<androidx.compose.ui.unit.IntOffset>(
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
