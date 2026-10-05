package com.mine.minechat.navigation

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith

/**
 * 页面切换转场动画（Navigation 3 全局共用，对齐 MR 的 RouteActivity）。
 *
 * 前进：新页从右侧整幅滑入；旧页向左移半幅 + 缩到 0.7 + 淡出（「压栈」观感）。
 * 返回：反向 —— 旧页从左滑回 + 0.7→1 放大淡入；当前页右滑出。
 * 首页（栈深 1）不滑动，只淡入淡出。
 *
 * 主页（HomeRoute）走 [HomePush] / [HomePop] 专项载体（2026-09-22 起 home 为 nav3 一等路由页，
 * 不再走 OverlayScene 覆盖层）：缩放与淡入全部在各页自己的 graphicsLayer 里自理
 * （app 壳 HomeZoom.kt 的 ChatZoomPane / HomeZoomPane，进度取自 nav3 每内容子转场）。
 */
object NavTransitions {

    /** 首页 / 根页面的纯淡入淡出（栈深 1 时使用）。 */
    val Fade: ContentTransform = fadeIn() togetherWith fadeOut()

    /** 前进（push）：新页右滑入，旧页左移 + 缩小 + 淡出。 */
    val Push: ContentTransform =
        slideInHorizontally { it } togetherWith
            slideOutHorizontally { -it / 2 } + scaleOut(targetScale = 0.7f) + fadeOut()

    /** 返回（pop）+ 手势预测返回：旧页从左滑回 + 放大淡入，当前页右滑出。 */
    val Pop: ContentTransform =
        slideInHorizontally { -it / 2 } + scaleIn(initialScale = 0.7f) + fadeIn() togetherWith
            slideOutHorizontally { it }

    /** 进主页（chat → home）：缩放载体，时长 [HomeEnterMillis]（两层同长，见下）。 */
    val HomePush: ContentTransform = zoomDurationCarrier(HomeEnterMillis)

    /** 回聊天（home → chat）：镜像回放载体，时长 [HomeExitMillis]。 */
    val HomePop: ContentTransform = zoomDurationCarrier(HomeExitMillis)

    /**
     * chat ↔ home 专项的「零视觉时长载体」：scaleIn/scaleOut 的目标值恒为 1f ⇒ **不产生任何像素变化**，
     * 只为把 AnimatedContent 的转场时钟撑满整段时长。两条理由缺一不可：
     * 1) nav3 **不设** `ExitTransition.KeepUntilTransitionsFinished`（NavDisplay.kt:844-852），出场内容在
     *    自己的 exit 播完即销毁（`shouldDisposeBlock` AnimatedContent.kt:1237-1241）——载体时长为 0
     *    会把出场页立刻拆掉，该页 graphicsLayer 里的缩放随之中断；
     * 2) nav3 默认转场 = 700ms（NavDisplay.android.kt:32-40），不覆盖则拖长时序、进度与 fraction 错轴。
     * 求解条件：本载体时长、两页各自 `pageVisibility` 的 tween 时长三者同值 ⇒ 转场时钟 = 进度时间轴。
     */
    private fun zoomDurationCarrier(millis: Int): ContentTransform =
        scaleIn(initialScale = 1f, animationSpec = tween(millis, easing = FastOutSlowInEasing)) togetherWith
            scaleOut(targetScale = 1f, animationSpec = tween(millis, easing = FastOutSlowInEasing))
}