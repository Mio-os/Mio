@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.mine.mio.core.designsystem.component

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioSpring
import com.mine.mio.core.designsystem.theme.style.springSpec

// 共享元素转场桥（app 壳 ↔ feature 页面的作用域下发层）：
// 两枚 CompositionLocal 下发两作用域，任一缺失自动回退无操作；两端同 key 即配对

// app 壳 SharedTransitionLayout 提供的全局共享作用域；未包裹时为 null（回退无操作）
val LocalSharedTransitionScope: ProvidableCompositionLocal<SharedTransitionScope?> = compositionLocalOf { null }

// 当前 Nav 页面的 AnimatedVisibilityScope；entry 未桥接时为 null（回退无操作）
val LocalNavAnimatedVisibilityScope: ProvidableCompositionLocal<AnimatedVisibilityScope?> = compositionLocalOf { null }

// 整元素飞行：两端内容完全一致时按同一图层缩放平移；key 全局唯一且两端一致。
// 若传入 restShape/otherShape，转场期在 Overlay 中按同频弹簧插值四角圆角，避免进出时硬切。
@Composable
fun Modifier.sharedElementTransition(
    key: String,
    restShape: CornerBasedShape? = null,
    otherShape: CornerBasedShape? = null,
): Modifier {
    val shared = LocalSharedTransitionScope.current
    val visibility = LocalNavAnimatedVisibilityScope.current
    if (shared == null || visibility == null) return this
    val kit = LocalMioStyleKit.current
    val motion = MaterialTheme.mioMotion
    val reducedMotion = LocalReducedMotion.current
    val cornerSpec = remember(motion, reducedMotion) {
        motion.springSpec<Float>(
            stiffness = Spring.StiffnessMediumLow,
            visibilityThreshold = 0.005f,
            reducedMotion = reducedMotion,
        )
    }
    val boundsTransform = rememberSharedBoundsTransform()
    val overlayClip = if (restShape != null || otherShape != null) {
        val zeroCorner = remember(kit.shapes.cornerCurve) { kit.shapes.shapeFor(0.dp) }
        val rest = restShape ?: zeroCorner
        val other = otherShape ?: zeroCorner
        val otherWeight = visibility.transition.animateFloat(
            transitionSpec = { cornerSpec },
            label = "shared-corner:$key",
        ) { state ->
            if (state == EnterExitState.Visible) 0f else 1f
        }
        remember(rest, other, otherWeight) { InterpolatedCornerOverlayClip(rest, other, otherWeight) }
    } else {
        null
    }
    return with(shared) {
        val state = rememberSharedContentState(key = key)
        if (overlayClip != null) {
            this@sharedElementTransition.sharedElement(
                sharedContentState = state,
                animatedVisibilityScope = visibility,
                boundsTransform = boundsTransform,
                clipInOverlayDuringTransition = overlayClip,
            )
        } else {
            this@sharedElementTransition.sharedElement(
                sharedContentState = state,
                animatedVisibilityScope = visibility,
                boundsTransform = boundsTransform,
            )
        }
    }
}

private class InterpolatedCornerOverlayClip(
    private val restShape: CornerBasedShape,
    private val otherShape: CornerBasedShape,
    private val otherWeight: State<Float>,
) : SharedTransitionScope.OverlayClip {
    private var clipPath: Path? = null

    override fun getClipPath(
        sharedContentState: SharedTransitionScope.SharedContentState,
        bounds: Rect,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Path {
        val t = otherWeight.value.coerceIn(0f, 1f)
        val size = bounds.size
        val topStart = lerp(restShape.topStart.toPx(size, density), otherShape.topStart.toPx(size, density), t)
        val topEnd = lerp(restShape.topEnd.toPx(size, density), otherShape.topEnd.toPx(size, density), t)
        val bottomEnd = lerp(restShape.bottomEnd.toPx(size, density), otherShape.bottomEnd.toPx(size, density), t)
        val bottomStart = lerp(restShape.bottomStart.toPx(size, density), otherShape.bottomStart.toPx(size, density), t)
        val rtl = layoutDirection == LayoutDirection.Rtl
        val path = clipPath ?: Path().also { clipPath = it }
        path.reset()
        path.addRoundRect(
            RoundRect(
                rect = bounds,
                topLeft = CornerRadius(if (rtl) topEnd else topStart),
                topRight = CornerRadius(if (rtl) topStart else topEnd),
                bottomRight = CornerRadius(if (rtl) bottomStart else bottomEnd),
                bottomLeft = CornerRadius(if (rtl) bottomEnd else bottomStart),
            ),
        )
        return path
    }
}

@Composable
private fun rememberSharedBoundsTransform(): BoundsTransform {
    val motion = MaterialTheme.mioMotion
    val reducedMotion = LocalReducedMotion.current
    return remember(motion, reducedMotion) {
        BoundsTransform { _, _ ->
            motion.springSpec(
                stiffness = Spring.StiffnessMediumLow,
                visibilityThreshold = Rect.VisibilityThreshold,
                reducedMotion = reducedMotion,
            )
        }
    }
}

// 边界飞行：两端内容/样式不同时只插值边界，内容交叉淡入淡出
@Composable
fun Modifier.sharedBoundsTransition(key: String, zIndexInOverlay: Float = 0f): Modifier {
    val shared = LocalSharedTransitionScope.current
    val visibility = LocalNavAnimatedVisibilityScope.current
    if (shared == null || visibility == null) return this
    val boundsTransform = rememberSharedBoundsTransform()
    return with(shared) {
        this@sharedBoundsTransition.sharedBounds(
            sharedContentState = rememberSharedContentState(key = key),
            animatedVisibilityScope = visibility,
            boundsTransform = boundsTransform,
            zIndexInOverlay = zIndexInOverlay,
        )
    }
}

@Composable
fun Modifier.sharedTransitionOverlayFade(zIndexInOverlay: Float): Modifier {
    val shared = LocalSharedTransitionScope.current
    val visibility = LocalNavAnimatedVisibilityScope.current
    if (shared == null || visibility == null) return this
    return with(visibility) {
        val overlay = with(shared) {
            // Keep the overlay through the page fade even if the shared bounds settle first.
            this@sharedTransitionOverlayFade.renderInSharedTransitionScopeOverlay(zIndexInOverlay) {
                isTransitionActive || visibility.transition.isRunning ||
                    visibility.transition.currentState != visibility.transition.targetState
            }
        }
        val instant = LocalReducedMotion.current ||
            LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
        val fadeSpec = mioSpring<Float>(stiffness = Spring.StiffnessMediumLow)
        overlay.animateEnterExit(
            enter = if (instant) EnterTransition.None else fadeIn(fadeSpec),
            exit = if (instant) ExitTransition.None else fadeOut(fadeSpec),
        )
    }
}

// 用户资料页共享元素 key（跨 feature 配对，两 feature 互禁依赖故上提公共层）；只剩头像共享
object UserProfileSharedKeys {
    // 头像：设置页头 ↔ 资料页大头像（整元素飞行）
    const val avatar = "user-profile-avatar"
}
