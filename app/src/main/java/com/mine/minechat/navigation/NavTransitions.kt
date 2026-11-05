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

// Navigation 3 全局页面转场：前进右滑入/返回左滑回，首页纯淡入淡出；主页走 HomePush/HomePop 专项载体
object NavTransitions {

    // 首页/根页面的纯淡入淡出（栈深 1 时使用）
    val Fade: ContentTransform = fadeIn() togetherWith fadeOut()

    // 前进（push）：新页右滑入，旧页左移 + 缩小 + 淡出
    val Push: ContentTransform =
        slideInHorizontally { it } togetherWith
            slideOutHorizontally { -it / 2 } + scaleOut(targetScale = 0.7f) + fadeOut()

    // 返回（pop）+ 手势预测返回：旧页从左滑回 + 放大淡入，当前页右滑出
    val Pop: ContentTransform =
        slideInHorizontally { -it / 2 } + scaleIn(initialScale = 0.7f) + fadeIn() togetherWith
            slideOutHorizontally { it }

    // 进主页（chat → home）：缩放载体，时长 HomeEnterMillis（两层同长）
    val HomePush: ContentTransform = zoomDurationCarrier(HomeEnterMillis)

    // 回聊天（home → chat）：镜像回放载体，时长 HomeExitMillis
    val HomePop: ContentTransform = zoomDurationCarrier(HomeExitMillis)

    // chat ↔ home 零视觉时长载体：不产生像素变化，只为撑满转场时钟（时长须与两页 pageVisibility 同值）
    private fun zoomDurationCarrier(millis: Int): ContentTransform =
        scaleIn(initialScale = 1f, animationSpec = tween(millis, easing = FastOutSlowInEasing)) togetherWith
            scaleOut(targetScale = 1f, animationSpec = tween(millis, easing = FastOutSlowInEasing))
}