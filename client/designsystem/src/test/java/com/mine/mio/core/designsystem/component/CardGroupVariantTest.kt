package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.rememberMonolithColors
import com.mine.mio.core.designsystem.theme.style.rememberSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.model.SurfacePackRecipes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CardGroupVariantTest {

    @get:Rule
    val compose = createComposeRule()

    private fun verifyGroupRendersAndClicks(kit: MioStyleKit) {
        var clicked = false
        compose.setContent {
            val pack = SurfacePackRecipes.defaultForStyleKit(kit.id)
            MioTheme(styleKit = kit) {
                val engine = rememberSurfaceEngine(activePack = pack, styleKit = kit)
                CompositionLocalProvider(LocalSurfaceEngine provides engine) {
                    var expanded by remember { mutableStateOf(false) }
                    CardGroup(title = { Text("设置分组") }) {
                        header { Text("子分区") }
                        item(
                            onClick = { clicked = true },
                            headlineContent = { Text("主条目") },
                            supportingContent = { Text("副说明") },
                        )
                        expandableItem(
                            expanded = expanded,
                            onExpandedChange = { expanded = it },
                            headlineContent = { Text("展开项") },
                        ) {
                            Text("已展开内容")
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("设置分组").assertIsDisplayed()
        compose.onNodeWithText("子分区").assertIsDisplayed()
        compose.onNodeWithText("主条目").performClick()
        assertTrue("点击主条目未触发回调 (${kit.id})", clicked)
        compose.onNodeWithText("展开项").performClick()
        compose.onNodeWithText("已展开内容").assertIsDisplayed()
    }

    @Test
    fun splitVariantRendersHeaderItemAndExpandable() {
        verifyGroupRendersAndClicks(MioStyleKits.Classic)
    }

    @Test
    fun singleEtchedNeumorphismVariantRendersUnifiedShellAndClicks() {
        verifyGroupRendersAndClicks(MioStyleKits.Neumorphism)
    }

    @Test
    fun singleHairlineInsetLiquidGlassVariantRendersUnifiedShellAndClicks() {
        verifyGroupRendersAndClicks(MioStyleKits.LiquidGlass)
    }

    @Test
    fun orthogonalLiquidGlassKitWithMonolithPackRendersCleanly() {
        var clicked = false
        compose.setContent {
            MioTheme(styleKit = MioStyleKits.LiquidGlass, darkTheme = false) {
                val engine = rememberSurfaceEngine(SurfacePackRecipes.Neumorphism, MioStyleKits.LiquidGlass)
                CompositionLocalProvider(LocalSurfaceEngine provides engine) {
                    CardGroup(title = { Text("正交混搭分组") }) {
                        item(onClick = { clicked = true }, headlineContent = { Text("条目一") })
                        item(headlineContent = { Text("条目二") })
                    }
                }
            }
        }
        compose.onNodeWithText("正交混搭分组").assertIsDisplayed()
        compose.onNodeWithText("条目一").performClick()
        assertTrue(clicked)
    }

    @Test
    fun directionalBevelZeroSizeDoesNotThrowAndPageCanvasMatchesOpticalBase() {
        var neuCanvas: Color? = null
        var neuBase: Color? = null
        var lgDarkCanvas: Color? = null
        compose.setContent {
            MioTheme(styleKit = MioStyleKits.Neumorphism, darkTheme = false) {
                val neuEngine = rememberSurfaceEngine(SurfacePackRecipes.Neumorphism, MioStyleKits.Neumorphism)
                CompositionLocalProvider(LocalSurfaceEngine provides neuEngine) {
                    neuCanvas = neuEngine.pageCanvasColor(Color.Magenta)
                    neuBase = rememberMonolithColors().base
                    // 0dp 退化尺寸下 135° 斜面描边安全跳过，绝不抛出 LinearGradient(0,0,0,0) 异常
                    Box(
                        modifier = Modifier
                            .size(0.dp)
                            .surface(neuEngine.surface(SurfaceSlot.FoldedBox, null), RoundedCornerShape(12.dp)),
                    )
                }
            }
            MioTheme(styleKit = MioStyleKits.LiquidGlass, darkTheme = true) {
                val lgEngine = rememberSurfaceEngine(SurfacePackRecipes.LiquidGlass, MioStyleKits.LiquidGlass)
                lgDarkCanvas = lgEngine.pageCanvasColor(Color.Magenta)
            }
        }
        compose.waitForIdle()
        assertEquals(neuBase, neuCanvas)
        assertEquals(Color.Black, lgDarkCanvas)
    }
}
