package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.floatingBarSurfaceStyle
import com.mine.mio.core.designsystem.theme.style.DelegatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.FloatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.surface

/**
 * 液态玻璃页面壳体渲染器：
 * - 顶层页 / 设置页 / 页签页复用悬浮大标题壳体 [FloatingPageChromeRenderer]；
 * - 悬浮顶/底胶囊装饰通过 [floatingNavChromeModifier] 在 `navUsesGlass` 开启时挂接液态玻璃折射底座（空 `glassBackdrop` 走画布回退），禁玻璃时退回标准悬浮表面；
 * - 主页底栏在开启液态玻璃色差透镜（`glassBackdrop != null && navUsesChromaticLens`）时，
 *   渲染 4 层水晶色散透镜底栏 [LiquidGlassHomeBottomBar]；禁用玻璃或无采样源时优雅回落 `defaultContent()`。
 */
object LiquidGlassPageChromeRenderer : DelegatingPageChromeRenderer(FloatingPageChromeRenderer) {
    @Composable
    override fun HomeBottomBar(
        tabs: List<MioHomeNavTabItem>,
        selectedTabIndex: Int,
        centerAction: MioHomeNavCenterAction,
        pagerPosition: (() -> Float)?,
        glassBackdrop: Backdrop?,
        modifier: Modifier,
        defaultContent: @Composable () -> Unit,
    ) {
        if (glassBackdrop != null && LocalSurfaceEngine.current.navUsesChromaticLens) {
            LiquidGlassHomeBottomBar(
                tabs = tabs,
                selectedTabIndex = selectedTabIndex,
                centerAction = centerAction,
                pagerPosition = pagerPosition,
                glassBackdrop = glassBackdrop,
                modifier = modifier,
            )
        } else {
            Box(modifier = modifier) {
                defaultContent()
            }
        }
    }

    @Composable
    override fun floatingNavChromeModifier(
        shape: Shape,
        glassBackdrop: Backdrop?,
    ): Modifier {
        val engine = LocalSurfaceEngine.current
        return if (engine.navUsesGlass) {
            Modifier.liquidGlassNavBar(backdrop = glassBackdrop, shape = shape)
        } else {
            Modifier.surface(floatingBarSurfaceStyle(engine), shape)
        }
    }
}
