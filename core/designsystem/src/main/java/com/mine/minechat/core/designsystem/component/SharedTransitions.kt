@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier

// 共享元素转场桥（app 壳 ↔ feature 页面的作用域下发层）：
// 两枚 CompositionLocal 下发两作用域，任一缺失自动回退无操作；两端同 key 即配对

// app 壳 SharedTransitionLayout 提供的全局共享作用域；未包裹时为 null（回退无操作）
val LocalSharedTransitionScope: ProvidableCompositionLocal<SharedTransitionScope?> = compositionLocalOf { null }

// 当前 Nav 页面的 AnimatedVisibilityScope；entry 未桥接时为 null（回退无操作）
val LocalNavAnimatedVisibilityScope: ProvidableCompositionLocal<AnimatedVisibilityScope?> = compositionLocalOf { null }

// 整元素飞行：两端内容完全一致时按同一图层缩放平移；key 全局唯一且两端一致
@Composable
fun Modifier.sharedElementTransition(key: String): Modifier {
    val shared = LocalSharedTransitionScope.current
    val visibility = LocalNavAnimatedVisibilityScope.current
    if (shared == null || visibility == null) return this
    return with(shared) {
        this@sharedElementTransition.sharedElement(
            sharedContentState = rememberSharedContentState(key = key),
            animatedVisibilityScope = visibility,
        )
    }
}

// 边界飞行：两端内容/样式不同时只插值边界，内容交叉淡入淡出
@Composable
fun Modifier.sharedBoundsTransition(key: String, zIndexInOverlay: Float = 0f): Modifier {
    val shared = LocalSharedTransitionScope.current
    val visibility = LocalNavAnimatedVisibilityScope.current
    if (shared == null || visibility == null) return this
    return with(shared) {
        this@sharedBoundsTransition.sharedBounds(
            sharedContentState = rememberSharedContentState(key = key),
            animatedVisibilityScope = visibility,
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
        overlay.animateEnterExit(enter = fadeIn(), exit = fadeOut())
    }
}

// 用户资料页共享元素 key（跨 feature 配对，两 feature 互禁依赖故上提公共层）；只剩头像共享
object UserProfileSharedKeys {
    // 头像：设置页头 ↔ 资料页大头像（整元素飞行）
    const val avatar = "user-profile-avatar"
}
