@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier

/**
 * 共享元素转场桥（app 壳 ↔ feature 页面的作用域下发层）。
 *
 * 共享元素所需两个作用域都在依赖链上游：[SharedTransitionScope] 由 app 壳的
 * SharedTransitionLayout 提供，[AnimatedVisibilityScope] 由 NavDisplay 每页的
 * AnimatedContent 提供（nav3 的 LocalNavAnimatedContentScope）。feature 模块只依赖
 * core:*，两头都够不着，故经两枚 CompositionLocal 下发：
 *
 * - app 壳在 SharedTransitionLayout 内 provide [LocalSharedTransitionScope]（全局唯一）；
 * - app 壳导航装配在需要共享元素的 entry 上 provide [LocalNavAnimatedVisibilityScope]（当页作用域）；
 * - feature 页面直接调 [sharedElementTransition] / [sharedBoundsTransition]，转场两端同 key 即配对；
 * - 任一作用域缺失（@Preview 渲染、未桥接的页面）自动回退无操作，页面照常渲染。
 */

/** app 壳 SharedTransitionLayout 提供的全局共享作用域；未包裹时为 null（回退无操作） */
val LocalSharedTransitionScope: ProvidableCompositionLocal<SharedTransitionScope?> = compositionLocalOf { null }

/** 当前 Nav 页面的 AnimatedVisibilityScope；entry 未桥接时为 null（回退无操作） */
val LocalNavAnimatedVisibilityScope: ProvidableCompositionLocal<AnimatedVisibilityScope?> = compositionLocalOf { null }

/**
 * 整元素飞行：两端内容完全一致（如同一枚 AvatarCircle）时按同一图层缩放平移过去。
 * key 须全局唯一且转场两端一致（约定见各 feature 的 navigation 包，如 assistant-avatar-<id>）。
 */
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

/**
 * 边界飞行：两端内容/样式不同（如列表 titleMedium ↔ 详情 titleLarge 的同名文字）时
 * 只插值边界，两端内容交叉淡入淡出（sharedBounds 默认 fadeIn/fadeOut），样式切换不拉伸不跳变。
 */
@Composable
fun Modifier.sharedBoundsTransition(key: String): Modifier {
    val shared = LocalSharedTransitionScope.current
    val visibility = LocalNavAnimatedVisibilityScope.current
    if (shared == null || visibility == null) return this
    return with(shared) {
        this@sharedBoundsTransition.sharedBounds(
            sharedContentState = rememberSharedContentState(key = key),
            animatedVisibilityScope = visibility,
        )
    }
}

/**
 * 用户资料页共享元素 key。跨 feature 配对（源端 = home 设置页签顶部用户头，feature/settings 的
 * SettingsUserHeader；目标端 = userprofile 资料页），两 feature 互禁依赖 → key 上提公共层
 * （助手系的 key 因两端同 feature 而留在其 navigation 包，此处不同）。单一用户档案，静态 key 无参数。
 * 源端原为 chat 抽屉 UserBar，2026-09-24 迁入设置页签（桥接 scope 随之自 chat entry 挪至 home entry）。
 * **2026-09-25 用户拍板：只剩头像共享**——原 name key（设置页头 Text ↔ 资料页名称输入框边界飞行）
 * 两端已同步摘除，key 随之删除。
 */
object UserProfileSharedKeys {
    /** 头像：设置页头小 AvatarCircle ↔ 资料页大 AvatarCircle（sharedElementTransition 整元素飞行） */
    const val avatar = "user-profile-avatar"
}
