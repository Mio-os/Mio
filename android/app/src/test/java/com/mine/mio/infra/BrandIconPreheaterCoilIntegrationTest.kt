package com.mine.mio.infra

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.size.Scale
import coil3.svg.SvgDecoder
import com.mine.mio.core.model.ModelInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 真实 Coil 3 + SvgDecoder + APK 资产集成测试（Robolectric `GraphicsMode.NATIVE`）：
 * 直接调用生产入口 `BrandIconPreheater.preheatToMemoryCache()`，校验预热产物能被 `BrandIcon.kt`
 * 在 24dp（模型行）与 16dp（提供商段头）真实渲染请求以 `DataSource.MEMORY_CACHE` 命中，且未预热图标仍走磁盘解码。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrandIconPreheaterCoilIntegrationTest {

    @Test
    fun `preheatToMemoryCache populates real Coil MemoryCache and hits for BrandIcon 24dp and 16dp requests`() =
        runBlocking {
            val app = ApplicationProvider.getApplicationContext<Application>()
            val imageLoader = ImageLoader.Builder(app)
                .components {
                    add(SvgDecoder.Factory())
                }
                .memoryCache {
                    MemoryCache.Builder()
                        .maxSizeBytes(8L * 1024L * 1024L)
                        .build()
                }
                .build()

            try {
                val models = listOf(
                    ModelInfo(
                        id = "m1",
                        wireId = "gpt-4o",
                        name = "GPT-4o",
                        providerId = "p1",
                        providerName = "OpenAI",
                    ),
                    ModelInfo(
                        id = "m2",
                        wireId = "kimi-k2",
                        name = "Kimi K2",
                        providerId = "p2",
                        providerName = "Moonshot",
                    ),
                )
                // 3.0 density × 24dp = 72px（与 MioApp.BRAND_ICON_PREHEAT_DP 一致）
                val preheatSizePx = 72
                val preheatedCount = BrandIconPreheater.preheatToMemoryCache(
                    context = app,
                    imageLoader = imageLoader,
                    models = models,
                    darkTheme = false,
                    iconSizePx = preheatSizePx,
                )
                assertEquals("Expected all 4 distinct brand SVG assets to decode cleanly", 4, preheatedCount)

                // 1) 模型行 24dp（72px）按 BrandIcon.kt 口径（Scale.FIT + Precision.INEXACT）必须命中 MEMORY_CACHE
                val modelHit = imageLoader.execute(
                    ImageRequest.Builder(app)
                        .data("file:///android_asset/icons/model/openai.svg")
                        .size(72)
                        .scale(Scale.FIT)
                        .precision(Precision.INEXACT)
                        .build(),
                )
                assertTrue("Expected SuccessResult for preheated openai.svg, got $modelHit", modelHit is SuccessResult)
                assertEquals(
                    "Preheated 24dp model SVG must hit Coil MEMORY_CACHE",
                    DataSource.MEMORY_CACHE,
                    (modelHit as SuccessResult).dataSource,
                )

                // 2) 提供商段头 16dp（48px）向下复用预热位图，同样必须命中 MEMORY_CACHE
                val providerHit = imageLoader.execute(
                    ImageRequest.Builder(app)
                        .data("file:///android_asset/icons/provider/moonshot.svg")
                        .size(48)
                        .scale(Scale.FIT)
                        .precision(Precision.INEXACT)
                        .build(),
                )
                assertTrue(
                    "Expected SuccessResult for preheated provider moonshot.svg, got $providerHit",
                    providerHit is SuccessResult,
                )
                assertEquals(
                    "Preheated 16dp provider SVG must hit Coil MEMORY_CACHE",
                    DataSource.MEMORY_CACHE,
                    (providerHit as SuccessResult).dataSource,
                )

                // 3) 主题变体（kimi-on-light.svg）同样必须命中 MEMORY_CACHE
                val kimiHit = imageLoader.execute(
                    ImageRequest.Builder(app)
                        .data("file:///android_asset/icons/model/kimi-on-light.svg")
                        .size(72)
                        .scale(Scale.FIT)
                        .precision(Precision.INEXACT)
                        .build(),
                )
                assertTrue("Expected SuccessResult for kimi-on-light.svg, got $kimiHit", kimiHit is SuccessResult)
                assertEquals(DataSource.MEMORY_CACHE, (kimiHit as SuccessResult).dataSource)

                // 4) 对照组：未预热的 deepseek-color.svg 不应误报 MEMORY_CACHE（证明上面命中是真实预热结果）
                val unpreheated = imageLoader.execute(
                    ImageRequest.Builder(app)
                        .data("file:///android_asset/icons/model/deepseek-color.svg")
                        .size(72)
                        .scale(Scale.FIT)
                        .precision(Precision.INEXACT)
                        .build(),
                )
                assertTrue("Expected SuccessResult for unpreheated deepseek-color.svg", unpreheated is SuccessResult)
                assertNotEquals(
                    "Unpreheated icon must NOT come from MEMORY_CACHE",
                    DataSource.MEMORY_CACHE,
                    (unpreheated as SuccessResult).dataSource,
                )
            } finally {
                imageLoader.shutdown()
            }
        }
}
