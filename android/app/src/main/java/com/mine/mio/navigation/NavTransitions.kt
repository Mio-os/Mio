package com.mine.mio.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.scene.Scene
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StyleNavTransitions
import com.mine.mio.core.designsystem.theme.style.tweenSpec
import com.mine.mio.core.model.log.MineLog

// Navigation 3 全局页面转场：按当前 StylePack 动效范式与系统减动效动态解析；
// 普通风格保留前进右滑入/返回左滑回与 HomePush/HomePop 专项载体，Instant 或 reducedMotion 时严格零动画直切。
object NavTransitions {

    // 首页/根页面的纯淡入淡出（栈深 1 时使用）
    val Fade: ContentTransform = StyleNavTransitions.DefaultFadeTransition

    // 前进（push）：新页右滑入，旧页左移 + 缩小 + 淡出
    val Push: ContentTransform = StyleNavTransitions.DefaultPushTransition

    // 返回（pop）+ 手势预测返回：旧页从左滑回 + 放大淡入，当前页右滑出
    val Pop: ContentTransform = StyleNavTransitions.DefaultPopTransition

    // 零动画直切转场（供 MotionParadigm.Instant 与 LocalReducedMotion 消费）
    val Instant: ContentTransform = StyleNavTransitions.Instant.fade

    // 进主页（chat → home）：缩放载体，时长 HomeEnterMillis（两层同长）
    val HomePush: ContentTransform = zoomDurationCarrier(HomeEnterMillis)

    // 回聊天（home → chat）：镜像回放载体，时长 HomeExitMillis
    val HomePop: ContentTransform = zoomDurationCarrier(HomeExitMillis)

    fun resolve(motion: StyleMotionTokens, reducedMotion: Boolean): StyleNavTransitions =
        motion.resolveNavTransitions(reducedMotion)

    fun homePushFor(motion: StyleMotionTokens, reducedMotion: Boolean): ContentTransform =
        if (reducedMotion || motion.paradigm == MotionParadigm.Instant) Instant else HomePush

    fun homePopFor(motion: StyleMotionTokens, reducedMotion: Boolean): ContentTransform =
        if (reducedMotion || motion.paradigm == MotionParadigm.Instant) Instant else HomePop

    // chat ↔ home 零视觉时长载体：不产生像素变化，只为按统一弹簧时长撑满转场时钟
    private fun zoomDurationCarrier(millis: Int): ContentTransform {
        val carrierSpec = StyleMotionTokens().tweenSpec<Float>(durationMillis = millis, easing = LinearEasing)
        return scaleIn(initialScale = 1f, animationSpec = carrierSpec) togetherWith
            scaleOut(targetScale = 1f, animationSpec = carrierSpec)
    }
}

internal fun AnimatedContentTransitionScope<Scene<NavKey>>.resolvePopTransition(
    zoomPair: Boolean,
    activeTransitions: StyleNavTransitions,
    activeHomePop: ContentTransform,
): ContentTransform =
    if (initialState.key == HomeContentKey && targetState.key == ChatContentKey) {
        activeHomePop
    } else {
        if (zoomPair) {
            MineLog.w(
                "AppNav",
                "缩放对判定失效(pop)：${targetState.key} ≠ ${ChatContentKey}（nav3 换 contentKey 公式？修 NavContentKeys 键定义）",
            )
        }
        activeTransitions.pop
    }
