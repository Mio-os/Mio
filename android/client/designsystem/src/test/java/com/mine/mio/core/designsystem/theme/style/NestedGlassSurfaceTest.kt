package com.mine.mio.core.designsystem.theme.style

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.mio.core.designsystem.theme.MioTheme
import dev.chrisbanes.haze.rememberHazeState
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 验证外层毛玻璃气泡内嵌套表面自动去二次 hazeBlur：
// 外层外侧保持 SurfaceFill.Glass，进入 LocalInsideGlassSurface=true 后自动降为半透明 Solid + 保留描边。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NestedGlassSurfaceTest {

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun codeBlockInsideGlassBubbleDowngradesFromNestedBlurToTranslucentSolid() {
        lateinit var outerCode: SurfaceStyle
        lateinit var nestedCode: SurfaceStyle
        compose.setContent {
            MioTheme(styleKit = DesignSystemTestFixtures.fakeFloatingPack) {
                val engine = LocalSurfaceEngine.current
                val haze = rememberHazeState()
                val out = engine.surface(SurfaceSlot.CodeBlock, haze)
                SideEffect { outerCode = out }
                CompositionLocalProvider(LocalInsideGlassSurface provides true) {
                    val inner = engine.surface(SurfaceSlot.CodeBlock, haze)
                    SideEffect { nestedCode = inner }
                }
            }
        }
        compose.waitForIdle()
        assertTrue("外层非嵌套场景应保持真实 Glass", outerCode.fill is SurfaceFill.Glass)
        val solid = nestedCode.fill as? SurfaceFill.Solid
        assertNotNull("气泡内嵌套代码块应降级为轻量半透明 Solid，禁止二次 hazeBlur", solid)
        assertTrue("嵌套玻璃底色应保持半透明层次", solid!!.color.alpha in 0.3f..0.7f)
        assertNotNull("嵌套代码块仍保留发丝描边", nestedCode.stroke)
    }
}
