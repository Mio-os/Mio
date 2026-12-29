package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.DesignSystemFakeBootstrapRule
import com.mine.mio.core.model.ModelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// 单行可横滑文本与模型卡/宽胶囊/只读行集成回归（Robolectric / JVM）：
// 覆盖超宽可横滑不误触点击、短文本零滚动正常点击、以及 ReadOnlyFieldRow 不挤扁左侧标签。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScrollableSingleLineTextTest {

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun `ModelCard超宽模型名可横滑查看且轻点仍正常选中`() {
        val longName = "gemini-2.5-pro-preview-05-06-ultra-long-variant-thinking-fast"
        var clicks by mutableIntStateOf(0)
        compose.setContent {
            MioTheme {
                Box(Modifier.width(220.dp)) {
                    ModelCard(
                        model = ModelInfo(
                            id = "m1",
                            wireId = longName,
                            name = longName,
                            providerId = "p1",
                            providerName = "Google",
                        ),
                        onClick = { clicks++ },
                        modifier = Modifier.testTag("card"),
                    )
                }
            }
        }
        compose.waitForIdle()

        // 在模型名所在上半区横滑：应滚动文本而不误触发卡片点击
        compose.onNodeWithTag("card").performTouchInput {
            down(Offset(width * 0.8f, height * 0.32f))
            moveBy(Offset(-width * 0.5f, 0f), delayMillis = 200)
            up()
        }
        compose.waitForIdle()
        assertEquals("横滑模型名不应误触发卡片点击", 0, clicks)

        // 轻点卡片正常回调选中
        compose.onNodeWithTag("card").performClick()
        compose.waitForIdle()
        assertEquals(1, clicks)
    }

    @Test
    fun `WideCapsule与ReadOnlyFieldRow承载超长路径不挤扁标签`() {
        val longPath = "/data/user/0/com.mine.mio/files/workenv/envs/project-alpha/rootfs/home/user/workspace/long-suffix"
        compose.setContent {
            MioTheme {
                Box(Modifier.width(240.dp)) {
                    Column {
                        WideCapsule(
                            text = longPath,
                            noneText = "未创建",
                            modifier = Modifier.testTag("capsule"),
                        )
                        ReadOnlyFieldRow(
                            label = "容器路径",
                            value = longPath,
                            modifier = Modifier.testTag("row"),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val labelBounds = compose.onNodeWithText("容器路径").getUnclippedBoundsInRoot()
        assertTrue(
            "左侧标签宽度不应被超长右侧值挤扁（width=${labelBounds.right - labelBounds.left}）",
            labelBounds.right - labelBounds.left > 20.dp,
        )
    }

    @Test
    fun `横滑中间态左右边缘淡出不捅穿胶囊底色发黑`() {
        val longPath = "/data/user/0/com.mine.mio/files/workenv/envs/project-alpha/rootfs/home/user/workspace/long-suffix"
        compose.setContent {
            MioTheme(darkTheme = false) {
                Box(
                    modifier = Modifier
                        .width(240.dp)
                        .background(Color.White),
                ) {
                    WideCapsule(
                        text = longPath,
                        noneText = "未创建",
                        modifier = Modifier.testTag("capsule"),
                    )
                }
            }
        }
        compose.waitForIdle()

        // 滑到中间位置，让左右两侧淡出同时生效
        compose.onNodeWithTag("capsule").performTouchInput {
            down(Offset(width * 0.8f, height * 0.5f))
            moveBy(Offset(-width * 0.45f, 0f), delayMillis = 150)
            up()
        }
        compose.waitForIdle()

        val bmp = compose.onNodeWithTag("capsule").captureToImage().asAndroidBitmap()
        // 采样左右两侧淡出区内的顶部内边距行（无文字笔画，理应保持胶囊亮底色，不得被 DstIn 捅穿变黑）
        val sampleY = (bmp.height * 0.18f).toInt().coerceIn(0, bmp.height - 1)
        val leftX = (bmp.width * 0.10f).toInt().coerceIn(0, bmp.width - 1)
        val rightX = (bmp.width * 0.90f).toInt().coerceIn(0, bmp.width - 1)
        val leftPixel = bmp.getPixel(leftX, sampleY)
        val rightPixel = bmp.getPixel(rightX, sampleY)
        val leftLuma = (android.graphics.Color.red(leftPixel) + android.graphics.Color.green(leftPixel) + android.graphics.Color.blue(leftPixel)) / 3
        val rightLuma = (android.graphics.Color.red(rightPixel) + android.graphics.Color.green(rightPixel) + android.graphics.Color.blue(rightPixel)) / 3
        assertTrue("左侧边缘淡出区底色发黑（luma=$leftLuma, argb=${leftPixel.toUInt().toString(16)}）", leftLuma > 180)
        assertTrue("右侧边缘淡出区底色发黑（luma=$rightLuma, argb=${rightPixel.toUInt().toString(16)}）", rightLuma > 180)
    }
}
