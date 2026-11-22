package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import dev.chrisbanes.haze.HazeState

// 背景作用域（D15）：最近祖先背景的采样身份 + 嵌套深度。
// 页面背景 depth = 0；容器（侧边栏等）自带背景时嵌套 provide depth+1；
// 玻璃表面解析取最近祖先各采各的——条目玻璃采侧边栏背景、侧边栏玻璃壳采页面背景。
@Immutable
data class Backdrop(
    val hazeState: HazeState,
    val depth: Int = 0,
)

val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

// D16 嵌套预算：同屏离屏玻璃层数上限 = 2（页面背景 → 侧边栏 → 条目到顶）
const val MaxGlassDepth = 2

// 环境采样源提取（纯函数，单测口径）：无背景 / 深度超预算 → null（该层玻璃降颗粒）
fun backdropHazeFor(backdrop: Backdrop?): HazeState? =
    if (backdrop != null && backdrop.depth < MaxGlassDepth) backdrop.hazeState else null
