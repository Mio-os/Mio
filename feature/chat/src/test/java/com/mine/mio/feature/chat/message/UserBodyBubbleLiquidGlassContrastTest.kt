package com.mine.mio.feature.chat.message

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.contentui.render.LocalMessageSurfaceVisible
import com.mine.mio.core.contentui.render.parseToArtifactCached
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.PresetThemes
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.designsystem.theme.style.SurfaceEngine
import com.mine.mio.core.model.SurfacePackRecipes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UserBodyBubbleLiquidGlassContrastTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `iOS 液态玻璃用户气泡中的链接与行内代码不得与 primary 气泡底色同色隐身`() {
        val sample = "看链接 https://example.com 和 `inlineCode` 内容"
        val artifact = parseToArtifactCached(sample, latex = false, cacheResult = false)
        var capturedScheme: ColorScheme? = null

        compose.setContent {
            val engine = SurfaceEngine(
                activePack = SurfacePackRecipes.LiquidGlass,
                styleKit = MioStyleKits.LiquidGlass,
            )
            MioTheme(
                themeId = PresetThemes.first().id,
                darkTheme = false,
                styleKit = MioStyleKits.LiquidGlass,
            ) {
                capturedScheme = MaterialTheme.colorScheme
                CompositionLocalProvider(LocalSurfaceEngine provides engine) {
                    UserBodyBubble(
                        content = sample,
                        config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false),
                        preparedArtifact = artifact,
                    )
                }
            }
        }
        compose.waitForIdle()

        val scheme = requireNotNull(capturedScheme)
        val node = compose.onNodeWithText("https://example.com", substring = true).fetchSemanticsNode()
        val annotated = node.config[SemanticsProperties.Text].first()
        val urlStart = annotated.text.indexOf("https://example.com")
        val urlEnd = urlStart + "https://example.com".length
        val codeStart = annotated.text.indexOf("inlineCode")
        val codeEnd = codeStart + "inlineCode".length

        val linkColor = annotated.spanStyles
            .lastOrNull { it.start <= urlStart && it.end >= urlEnd && it.item.color != Color.Unspecified }
            ?.item?.color ?: scheme.onPrimary
        val codeSpan = annotated.spanStyles
            .lastOrNull { it.start <= codeStart && it.end >= codeEnd && it.item.color != Color.Unspecified }
            ?.item
        val codeColor = codeSpan?.color ?: scheme.onPrimary

        assertNotEquals("链接颜色不得与 primary 气泡底色相同", scheme.primary, linkColor)
        assertEquals("链接颜色在强调色实底上应切至高对比 onPrimary", scheme.onPrimary, linkColor)
        assertTrue(
            "链接与 primary 气泡底色对比度不足 3.0:1 (actual=${wcagContrast(linkColor, scheme.primary)})",
            wcagContrast(linkColor, scheme.primary) >= 3.0,
        )
        assertNotEquals("行内代码颜色不得与 primary 气泡底色相同", scheme.primary, codeColor)
        assertEquals("行内代码颜色在强调色实底上应切至高对比 onPrimary", scheme.onPrimary, codeColor)
        assertTrue(
            "行内代码与 primary 气泡底色对比度不足 3.0:1 (actual=${wcagContrast(codeColor, scheme.primary)})",
            wcagContrast(codeColor, scheme.primary) >= 3.0,
        )
        assertNotEquals("行内代码在强调色实底上应具备柔和区分底色", Color.Unspecified, codeSpan?.background)
    }

    @Test
    fun `iOS 液态玻璃深色模式用户气泡链接与行内代码同样高对比`() {
        val sample = "暗色链接 [文档](https://example.com) 和 `cmd`"
        val artifact = parseToArtifactCached(sample, latex = false, cacheResult = false)
        var capturedScheme: ColorScheme? = null

        compose.setContent {
            val engine = SurfaceEngine(
                activePack = SurfacePackRecipes.LiquidGlass,
                styleKit = MioStyleKits.LiquidGlass,
            )
            MioTheme(
                themeId = PresetThemes.last().id,
                darkTheme = true,
                styleKit = MioStyleKits.LiquidGlass,
            ) {
                capturedScheme = MaterialTheme.colorScheme
                CompositionLocalProvider(LocalSurfaceEngine provides engine) {
                    UserBodyBubble(
                        content = sample,
                        config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false),
                        preparedArtifact = artifact,
                    )
                }
            }
        }
        compose.waitForIdle()

        val scheme = requireNotNull(capturedScheme)
        val node = compose.onNodeWithText("文档", substring = true).fetchSemanticsNode()
        val annotated = node.config[SemanticsProperties.Text].first()
        val docStart = annotated.text.indexOf("文档")
        val docEnd = docStart + "文档".length
        val linkColor = annotated.spanStyles
            .lastOrNull { it.start <= docStart && it.end >= docEnd && it.item.color != Color.Unspecified }
            ?.item?.color ?: scheme.onPrimary

        assertNotEquals(scheme.primary, linkColor)
        assertEquals(scheme.onPrimary, linkColor)
        assertTrue(wcagContrast(linkColor, scheme.primary) >= 3.0)
    }

    @Test
    fun `iOS 液态玻璃用户气泡内嵌套 details 折叠卡自动重置回中性链接色，避免浅底白字`() {
        val sample = "<details open><summary>标题</summary><a href=\"https://nested.example.com\">嵌套链接</a></details>"
        val artifact = parseToArtifactCached(sample, latex = false, cacheResult = false)
        var capturedScheme: ColorScheme? = null

        compose.setContent {
            val engine = SurfaceEngine(
                activePack = SurfacePackRecipes.LiquidGlass,
                styleKit = MioStyleKits.LiquidGlass,
            )
            MioTheme(
                themeId = PresetThemes.first().id,
                darkTheme = false,
                styleKit = MioStyleKits.LiquidGlass,
            ) {
                capturedScheme = MaterialTheme.colorScheme
                CompositionLocalProvider(LocalSurfaceEngine provides engine) {
                    UserBodyBubble(
                        content = sample,
                        config = MessageDisplayConfig(
                            markdownEnabled = true,
                            latexEnabled = false,
                            htmlEnabled = true,
                        ),
                        preparedArtifact = artifact,
                    )
                }
            }
        }
        compose.waitForIdle()

        val scheme = requireNotNull(capturedScheme)
        val node = compose.onNodeWithText("嵌套链接", substring = true).fetchSemanticsNode()
        val annotated = node.config[SemanticsProperties.Text].first()
        val urlStart = annotated.text.indexOf("嵌套链接")
        val urlEnd = urlStart + "嵌套链接".length
        val linkColor = annotated.spanStyles
            .lastOrNull { it.start <= urlStart && it.end >= urlEnd && it.item.color != Color.Unspecified }
            ?.item?.color

        assertEquals("嵌套中性 details 卡内的链接必须重置为 primary 强调色", scheme.primary, linkColor)
    }

    @Test
    fun `iOS 液态玻璃关闭显示消息气泡时用户正文与链接均回退中性色`() {
        val sample = "无气泡测试 https://example.com"
        val artifact = parseToArtifactCached(sample, latex = false, cacheResult = false)
        var capturedScheme: ColorScheme? = null
        var hiddenBubbleContentColor: Color? = null

        compose.setContent {
            val engine = SurfaceEngine(
                activePack = SurfacePackRecipes.LiquidGlass,
                styleKit = MioStyleKits.LiquidGlass,
            )
            MioTheme(
                themeId = PresetThemes.first().id,
                darkTheme = false,
                styleKit = MioStyleKits.LiquidGlass,
            ) {
                capturedScheme = MaterialTheme.colorScheme
                hiddenBubbleContentColor = engine.userBubbleContentColor(surfaceVisible = false)
                CompositionLocalProvider(
                    LocalSurfaceEngine provides engine,
                    LocalMessageSurfaceVisible provides false,
                ) {
                    UserBodyBubble(
                        content = sample,
                        config = MessageDisplayConfig(
                            messageBubble = false,
                            markdownEnabled = true,
                            latexEnabled = false,
                        ),
                        preparedArtifact = artifact,
                    )
                }
            }
        }
        compose.waitForIdle()

        val scheme = requireNotNull(capturedScheme)
        assertEquals("关闭气泡外壳时正文必须回退 onSurface", scheme.onSurface, hiddenBubbleContentColor)
        val node = compose.onNodeWithText("https://example.com", substring = true).fetchSemanticsNode()
        val annotated = node.config[SemanticsProperties.Text].first()
        val urlStart = annotated.text.indexOf("https://example.com")
        val urlEnd = urlStart + "https://example.com".length
        val linkColor = annotated.spanStyles
            .lastOrNull { it.start <= urlStart && it.end >= urlEnd && it.item.color != Color.Unspecified }
            ?.item?.color

        assertEquals("关闭气泡外壳时链接应回到中性底上的 primary 强调色", scheme.primary, linkColor)
    }

    private fun wcagContrast(a: Color, b: Color): Double {
        val la = wcagLuminance(a)
        val lb = wcagLuminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun wcagLuminance(c: Color): Double {
        fun channel(v: Float): Double {
            val s = v.coerceIn(0f, 1f).toDouble()
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }
}
