package com.mine.mio.feature.chat.message

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mine.mio.core.color.lightCodeHighlightColors
import com.mine.mio.core.color.lightExtendColors
import com.mine.mio.core.color.lightFlowColors
import com.mine.mio.core.color.resolveBuiltInInkPack
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.InkPackId
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.designsystem.theme.LocalStyleColors
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalStaticBlurredBackdrop
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.StaticBlurredBackdropState
import com.mine.mio.core.designsystem.theme.style.StyleResolver
import com.mine.mio.core.designsystem.theme.style.SurfaceEngine
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.model.AssistantHeaderDisplay
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.StyleTuningValue
import com.mine.mio.feature.chat.message.parts.TurnProcessPill
import com.mine.mio.feature.chat.message.parts.extractAssistantProcessTimeline
import com.mine.mio.feature.chat.message.parts.turnProcessPillTag
import dev.chrisbanes.haze.HazeState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 真像素回归测试：验证主聊天消息头头像（模型 / 助手 / 用户）与同排 TurnProcessPill
 * 在毛玻璃与液态玻璃材质下真实透出预模糊壁纸色（不再回落为硬编码纯白 surfaceBright）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageHeaderGlassSurfaceTest {

    @get:Rule
    val compose = createComposeRule()

    private fun solidBlueBackdrop(): StaticBlurredBackdropState {
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color(0xFF0048FF).toArgb())
        }
        return StaticBlurredBackdropState().apply {
            updateBounds(Offset.Zero, IntSize(400, 400))
            setPreBlurredImage(bmp.asImageBitmap())
        }
    }

    private fun countBlueTintedGlassPixels(tag: String): Int {
        val map = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
        var tinted = 0
        for (y in 0 until map.height) {
            for (x in 0 until map.width) {
                val c = map[x, y]
                // 若底色仍是旧版硬编码纯白 surfaceBright（R≈G≈B≈1），blue - red ≈ 0；
                // 吃透蓝色预模糊毛玻璃后，像素会明显偏蓝（blue - red >= 0.15）。
                if (c.alpha > 0.5f && (c.blue - c.red) >= 0.15f) {
                    tinted += 1
                }
            }
        }
        return tinted
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun modelAndAssistantAvatarsAndProcessPillBleedFrostedWallpaperInsteadOfOpaqueWhite() {
        val haze = HazeState()
        val backdrop = solidBlueBackdrop()
        val colors = lightColorScheme(
            surfaceBright = Color.White,
            surfaceContainerHigh = Color(0xFFF5F5F5),
            onSurface = Color.Black,
        )
        val resolvedGlass = StyleResolver.resolve(
            pack = MioOriginalPack,
            rawTuning = mapOf("surface_opacity" to StyleTuningValue.FloatVal(0.45f)),
            baseInput = BaseColorInput(
                scheme = colors,
                textColors = textColors(colors, lightExtendColors()),
                extendColors = lightExtendColors(),
                codeHighlightColors = lightCodeHighlightColors(colors.onSurface),
                flow = lightFlowColors(),
                ink = resolveBuiltInInkPack(InkPackId.STANDARD),
                isDark = false,
            ),
            allowGlass = true,
        )
        val glassEngine = SurfaceEngine(resolvedGlass)
        val baseConfig = MessageDisplayConfig(
            hazeState = haze,
            assistantName = " ",
            modelName = " ",
            userName = " ",
            userAvatar = true,
            dateTime = false,
        )
        val timeline = extractAssistantProcessTimeline(
            listOf(ChatMessagePart.Thinking("思考", createdAt = 1_000L, finishedAt = 2_000L)),
        )

        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(2f),
                LocalMioStyleKit provides resolvedGlass.pack,
                LocalMioIconPack provides resolvedGlass.pack.iconPack,
                LocalStyleColors provides resolvedGlass.colors,
                LocalSurfaceEngine provides glassEngine,
                LocalStaticBlurredBackdrop provides backdrop,
            ) {
                MaterialTheme(colorScheme = resolvedGlass.colors.colorScheme) {
                    Box(Modifier.size(32.dp).testTag("model_avatar")) {
                        MessageHeader(
                            isUser = false,
                            config = baseConfig.copy(assistantHeader = AssistantHeaderDisplay.Model),
                            createdAt = 0L,
                        )
                    }
                    Box(Modifier.size(32.dp).testTag("assistant_avatar")) {
                        MessageHeader(
                            isUser = false,
                            config = baseConfig.copy(assistantHeader = AssistantHeaderDisplay.Assistant),
                            createdAt = 0L,
                        )
                    }
                    Box(Modifier.size(160.dp, 32.dp).testTag("user_header")) {
                        MessageHeader(
                            isUser = true,
                            config = baseConfig,
                            createdAt = 0L,
                        )
                    }
                    TurnProcessPill(
                        timeline = timeline,
                        turnHeadMessageId = "m1",
                        hazeState = haze,
                        onClick = {},
                    )
                }
            }
        }
        compose.waitForIdle()

        assertTrue(
            "Model avatar must show blue pre-blurred glass rather than opaque white",
            countBlueTintedGlassPixels("model_avatar") > 400,
        )
        assertTrue(
            "Assistant avatar must show blue pre-blurred glass rather than opaque white",
            countBlueTintedGlassPixels("assistant_avatar") > 400,
        )
        assertTrue(
            "User avatar must show blue pre-blurred glass rather than opaque white",
            countBlueTintedGlassPixels("user_header") > 400,
        )
        assertTrue(
            "TurnProcessPill must show blue pre-blurred glass rather than flat tint fallback",
            countBlueTintedGlassPixels(turnProcessPillTag("m1")) > 400,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun modelAvatarConsumesCrystalGlassInLiquidGlassPack() {
        val haze = HazeState()
        val backdrop = solidBlueBackdrop()
        val colors = lightColorScheme(
            surfaceBright = Color.White,
            surfaceContainer = Color(0xFFF5F5F5),
            onSurface = Color.Black,
        )
        val resolvedLiquid = StyleResolver.resolve(
            pack = LiquidGlassPack,
            rawTuning = mapOf("glass_opacity" to StyleTuningValue.FloatVal(0.45f)),
            baseInput = BaseColorInput(
                scheme = colors,
                textColors = textColors(colors, lightExtendColors()),
                extendColors = lightExtendColors(),
                codeHighlightColors = lightCodeHighlightColors(colors.onSurface),
                flow = lightFlowColors(),
                ink = resolveBuiltInInkPack(InkPackId.STANDARD),
                isDark = false,
            ),
            allowGlass = true,
        )
        val liquidEngine = SurfaceEngine(resolvedLiquid)

        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(2f),
                LocalMioStyleKit provides resolvedLiquid.pack,
                LocalMioIconPack provides resolvedLiquid.pack.iconPack,
                LocalStyleColors provides resolvedLiquid.colors,
                LocalSurfaceEngine provides liquidEngine,
                LocalStaticBlurredBackdrop provides backdrop,
            ) {
                MaterialTheme(colorScheme = resolvedLiquid.colors.colorScheme) {
                    Box(Modifier.size(32.dp).testTag("liquid_model_avatar")) {
                        MessageHeader(
                            isUser = false,
                            config = MessageDisplayConfig(
                                hazeState = haze,
                                assistantHeader = AssistantHeaderDisplay.Model,
                                modelName = " ",
                                dateTime = false,
                            ),
                            createdAt = 0L,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        assertTrue(
            "LiquidGlass model avatar must bleed pre-blurred blue crystal backdrop",
            countBlueTintedGlassPixels("liquid_model_avatar") > 400,
        )
    }
}
