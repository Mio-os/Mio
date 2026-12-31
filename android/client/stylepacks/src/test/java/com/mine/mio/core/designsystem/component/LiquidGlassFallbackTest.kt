package com.mine.mio.core.designsystem.component

import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.glassLensSurfaceAlphas
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.glassNavTintAlpha
import org.junit.Assert.assertTrue
import org.junit.Test

// 液态玻璃低版本 Android（API 29-32）降级回退数值回归测试：
// ① API < 31 无硬件 RenderEffect 模糊时，门板遮罩必须抬高到 >= 0.85f 防止清晰底层文字重影；
// ② API 31+ 保持通透玻璃参数；
// ③ API < 33 无 RuntimeShader 折射透镜时，按住/拖动期胶囊底色必须保持可见（>= 0.80f），不可视觉消失。
class LiquidGlassFallbackTest {

    @Test
    fun `API低于31无硬件模糊时抬高雾面遮罩不透明度`() {
        val lightFallback = glassNavTintAlpha(isDark = false, supportsBlur = false)
        val darkFallback = glassNavTintAlpha(isDark = true, supportsBlur = false)
        val lightBlur = glassNavTintAlpha(isDark = false, supportsBlur = true)
        val darkBlur = glassNavTintAlpha(isDark = true, supportsBlur = true)

        assertTrue("浅色降级遮罩应足够可读（actual=$lightFallback）", lightFallback >= 0.88f)
        assertTrue("深色降级遮罩应足够可读（actual=$darkFallback）", darkFallback >= 0.85f)
        assertTrue("支持模糊时浅色应保持通透（actual=$lightBlur）", lightBlur < lightFallback)
        assertTrue("支持模糊时深色应保持通透（actual=$darkBlur）", darkBlur < darkFallback)
    }

    @Test
    fun `API低于33无折射着色器时按压拖动期指示胶囊不消失`() {
        val (restPressedFallback, activePressedFallback) = glassLensSurfaceAlphas(
            pressProgress = 1f,
            supportsLens = false,
        )
        val (restPressedNative, activePressedNative) = glassLensSurfaceAlphas(
            pressProgress = 1f,
            supportsLens = true,
        )

        assertTrue("无透镜着色器时按压满程仍需保留胶囊底色（actual=$restPressedFallback）", restPressedFallback >= 0.8f)
        assertTrue("无透镜着色器时按压高光 alpha 应到 1（actual=$activePressedFallback）", activePressedFallback == 1f)
        assertTrue("原生透镜按压满程应退隐静止底色让位折射（actual=$restPressedNative）", restPressedNative == 0f)
        assertTrue("原生透镜按压满程应启用折射叠层（actual=$activePressedNative）", activePressedNative == 1f)
    }
}
