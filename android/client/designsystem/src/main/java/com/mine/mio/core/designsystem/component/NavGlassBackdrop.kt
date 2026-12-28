package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine

/**
 * 悬浮导航栏玻璃采样源标准插槽：统一由设计系统根据当前表面引擎是否启用透光模糊创建 [LayerBackdrop]，
 * 业务页面（如 `HomeScreen`）只声明页面底色即可消费，无需查询具体材质基底属性。
 */
@Composable
fun rememberNavGlassBackdrop(
    pageBg: Color,
    enabled: Boolean = true,
): LayerBackdrop? {
    if (!enabled || !LocalSurfaceEngine.current.navUsesGlass) return null
    return rememberLayerBackdrop {
        drawRect(pageBg)
        drawContent()
    }
}
