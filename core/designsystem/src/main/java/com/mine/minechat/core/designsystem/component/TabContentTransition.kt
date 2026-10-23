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

/**
 * 页签内容切换动效词汇表（2026-10-23 用户令「动画是公共的，骨架直接传入一个参数就能调用」）。
 *
 * 设计：**动效本身住公共层、由页面按语义选型**——骨架只认这个枚举，不认识具体动画；
 * 页面不写任何 animation API，只传一个值。新增动效 = 加一个枚举项 + 一个 when 分支。
 *
 * 选型依据（Material Motion 两轴模型 + 用户手感裁定）：
 *  - [Slide]：**默认**（2026-10-23 用户令「真正的左右滑动，像手机翻屏那样衔接的」）——**整幅衔接推**：
 *    当前屏整幅向一侧移出、新屏贴着它的边缘整幅跟进，两屏同速同向、无淡化、无空档
 *    （胶片/ViewPager 观感）；方向随页签字号增减自动判定；
 *  - [SharedAxisX]：Material 含蓄版（位移 1/4 + 交叉淡化，两份错位叠变）——用户已否，留作可选；
 *  - [FadeThrough]：同级、**无方向感**内容的标准形态（旧的先缩没、空档、新的再长出）；
 *  - [Fade]：最轻，仅透明度交叉；
 *  - [None]：瞬切（性能敏感或内容本身带自己的进场动画时用）。
 *
 * 参数全部按 Material 规范或实测手感取（Slide/SharedAxis 300ms + FastOutSlowIn；Fade Through 90/15/210ms）。
 */
enum class TabContentTransition {
    Slide,
    SharedAxisX,
    FadeThrough,
    Fade,
    None,
}

// Fade Through：出 90ms + 空档 15ms + 入 210ms = 总 300ms（Material 规范原值）
private const val FadeThroughOutMillis = 90
private const val FadeThroughGapMillis = 15
private const val FadeThroughInMillis = 210
/** 出场收 / 进场起的缩放系数（穿透感来自这 8% 的尺寸差；再大会像「放大动画」）。 */
private const val FadeThroughScale = 0.92f

// Slide（整幅衔接推）：300ms，两屏同一条 spec ⇒ 速度完全一致，衔接不断
private const val SlideMillis = 300

// Shared Axis X：300ms、位移 1/4 屏（Material 含蓄版）
private const val SharedAxisMillis = 300
private const val SharedAxisOffsetDivisor = 4

// 纯淡入淡出：150ms
private const val FadeMillis = 150

/**
 * 按选型给出 [androidx.compose.animation.AnimatedContent] 的转场规格。
 * `Int` 页签字号参与方向判定（[TabContentTransition.Slide] / [TabContentTransition.SharedAxisX]
 * 用**序号增减**定推挽方向，所以调用方传字号即可，不需要额外传方向）。
 */
fun AnimatedContentTransitionScope<Int>.tabContentTransform(
    kind: TabContentTransition,
): ContentTransform = when (kind) {
    TabContentTransition.Slide -> slideFull()
    TabContentTransition.SharedAxisX -> sharedAxisX()
    TabContentTransition.FadeThrough -> fadeThrough()
    TabContentTransition.Fade -> fadeCross()
    TabContentTransition.None -> EnterTransition.None togetherWith ExitTransition.None
}

/**
 * **整幅衔接推**（真·左右滑，手机翻屏/ViewPager 观感）：
 * 进场自 +1 屏宽滑到 0、出场自 0 滑到 −1 屏宽（反向镜像），**两条同一 spec** ——
 * 两屏像一张连续胶片一起平移，中间无空隙无重叠；**不淡化**（淡了就成了错位叠变，正是要避免的）。
 * 调用方必须给 AnimatedContent 加 `clipToBounds()`：否则滑出的那屏会画到容器外
 * （带水平内边距的页面会看见它露在边距里）。
 */
private fun AnimatedContentTransitionScope<Int>.slideFull(): ContentTransform {
    // 方向 = 页签字号增减（新页在右侧 ⇒ 两屏一起左移：新页自右进、旧页向左出；反向镜像）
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
    // 方向 = 序号增减（新页在右侧 ⇒ 从右推入、旧页向左退场；反向镜像）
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
