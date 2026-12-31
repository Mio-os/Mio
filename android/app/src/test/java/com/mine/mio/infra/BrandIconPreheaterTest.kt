package com.mine.mio.infra

import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.log.MineLog
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BrandIconPreheaterTest {

    @AfterEach
    fun tearDown() {
        MineLog.reset()
    }

    @Test
    fun `when models list is empty, falls back to curated default brands capped at maxCount`() {
        val lightUris = BrandIconPreheater.selectIconAssetUris(
            models = emptyList(),
            darkTheme = false,
            maxCount = BrandIconPreheater.DEFAULT_MAX_PREHEAT_ICONS,
        )
        assertTrue(lightUris.isNotEmpty(), "Expected non-empty default icon URIs")
        assertTrue(lightUris.size <= BrandIconPreheater.DEFAULT_MAX_PREHEAT_ICONS)
        assertEquals(lightUris.distinct().size, lightUris.size, "Expected all URIs to be distinct")
        assertTrue(
            lightUris.all { it.startsWith("file:///android_asset/icons/") },
            "All URIs must point to android_asset/icons: $lightUris",
        )
        assertTrue(
            lightUris.any { it.startsWith("file:///android_asset/icons/model/") },
            "Expected at least one model icon URI: $lightUris",
        )
        assertTrue(
            lightUris.any { it.startsWith("file:///android_asset/icons/provider/") },
            "Expected at least one provider icon URI: $lightUris",
        )
        assertTrue("file:///android_asset/icons/model/kimi-on-light.svg" in lightUris)

        val darkUris = BrandIconPreheater.selectIconAssetUris(
            models = emptyList(),
            darkTheme = true,
            maxCount = BrandIconPreheater.DEFAULT_MAX_PREHEAT_ICONS,
        )
        assertTrue("file:///android_asset/icons/model/kimi-on-dark.svg" in darkUris)
        assertFalse("file:///android_asset/icons/model/kimi-on-light.svg" in darkUris)

        val cappedUris = BrandIconPreheater.selectIconAssetUris(
            models = emptyList(),
            darkTheme = false,
            maxCount = 6,
        )
        assertEquals(6, cappedUris.size)
        assertTrue(cappedUris.any { it.startsWith("file:///android_asset/icons/model/") })
        assertTrue(cappedUris.any { it.startsWith("file:///android_asset/icons/provider/") })
        assertTrue(
            BrandIconPreheater.selectIconAssetUris(
                models = emptyList(),
                darkTheme = false,
                maxCount = 0,
            ).isEmpty(),
        )
    }

    @Test
    fun `extracts deduplicated provider and model asset URIs from active models respecting darkTheme`() {
        val models = listOf(
            ModelInfo(
                id = "m1",
                wireId = "kimi-k2",
                name = "Kimi K2",
                providerId = "p1",
                providerName = "Moonshot",
            ),
            ModelInfo(
                id = "m2",
                wireId = "kimi-k2-thinking",
                name = "Kimi K2 Thinking",
                providerId = "p1",
                providerName = "Moonshot",
            ),
            ModelInfo(
                id = "m3",
                wireId = "claude-sonnet-4",
                name = "Claude Sonnet 4",
                providerId = "p2",
                providerName = "Anthropic",
            ),
            ModelInfo(
                id = "m4",
                wireId = "claude-opus-4",
                name = "Claude Opus 4",
                providerId = "p2",
                providerName = "Anthropic",
            ),
        )

        val lightUris = BrandIconPreheater.selectIconAssetUris(
            models = models,
            darkTheme = false,
        )
        assertEquals(4, lightUris.size, "Duplicates across shared brand/provider must be emitted once: $lightUris")
        assertTrue("file:///android_asset/icons/model/kimi-on-light.svg" in lightUris)
        assertFalse("file:///android_asset/icons/model/kimi-on-dark.svg" in lightUris)
        assertTrue("file:///android_asset/icons/model/claude-color.svg" in lightUris)
        assertTrue("file:///android_asset/icons/provider/moonshot.svg" in lightUris)
        assertTrue("file:///android_asset/icons/provider/anthropic.svg" in lightUris)

        val darkUris = BrandIconPreheater.selectIconAssetUris(
            models = models,
            darkTheme = true,
        )
        assertEquals(4, darkUris.size, "Duplicates across shared brand/provider must be emitted once: $darkUris")
        assertTrue("file:///android_asset/icons/model/kimi-on-dark.svg" in darkUris)
        assertFalse("file:///android_asset/icons/model/kimi-on-light.svg" in darkUris)
        assertTrue("file:///android_asset/icons/model/claude-color.svg" in darkUris)
        assertTrue("file:///android_asset/icons/provider/moonshot.svg" in darkUris)
        assertTrue("file:///android_asset/icons/provider/anthropic.svg" in darkUris)
    }

    @Test
    fun `respects maxCount cap when node has 100+ models`() {
        val modelBrands = listOf(
            "gpt-4o", "claude-sonnet-4", "gemini-2.5", "deepseek-chat", "qwen-max",
            "kimi-k2", "glm-4", "doubao-pro", "grok-3", "llama-3",
            "minimax-m1", "mistral-large", "hunyuan-turbo", "stepfun-2", "mimo-7b",
            "gemma-3", "nemotron-70b", "ling-lite", "longcat-flash", "ai360-pro",
        )
        val providerBrands = listOf(
            "openai", "anthropic", "google", "deepseek", "bailian",
            "moonshot", "zhipu", "doubao", "openrouter", "siliconcloud",
            "groq", "together", "mistral", "nvidia", "huggingface",
            "azure", "aws", "ollama", "cohere", "cerebras",
        )
        val models = (0 until 105).map { idx ->
            val brand = modelBrands[idx % modelBrands.size]
            val provider = providerBrands[idx % providerBrands.size]
            ModelInfo(
                id = "model-$idx",
                wireId = "$brand-v$idx",
                name = "$brand $idx",
                providerId = "provider-${idx % providerBrands.size}",
                providerName = provider,
            )
        }

        val result = BrandIconPreheater.selectIconAssetUris(
            models = models,
            darkTheme = false,
            maxCount = 12,
        )
        assertTrue(result.size <= 12, "Expected size <= 12, got ${result.size}")
        assertEquals(12, result.size, "Expected exact cap of 12 distinct icons")
        assertEquals(result.distinct().size, result.size)
        assertTrue(result.all { it.startsWith("file:///android_asset/icons/") })
    }

    @Test
    fun `preheatUris bounds concurrency, logs non-cancellation errors without aborting, and rethrows CancellationException`() {
        val warnings = CopyOnWriteArrayList<String>()
        MineLog.install { level, tag, message, _ ->
            if (level == MineLog.Level.W) {
                warnings += "$tag:$message"
            }
        }

        val uris = (1..12).map { "file:///android_asset/icons/model/icon-$it.svg" }
        val active = AtomicInteger(0)
        val peakConcurrency = AtomicInteger(0)

        val decodedCount = runBlocking {
            BrandIconPreheater.preheatUris(
                uris = uris,
                dispatcher = Dispatchers.IO,
                maxConcurrency = 4,
            ) { uri ->
                val current = active.incrementAndGet()
                peakConcurrency.accumulateAndGet(current, ::maxOf)
                try {
                    delay(15)
                    when {
                        uri.endsWith("icon-3.svg") -> throw IllegalStateException("corrupt svg")
                        uri.endsWith("icon-7.svg") -> false
                        else -> true
                    }
                } finally {
                    active.decrementAndGet()
                }
            }
        }

        assertEquals(10, decodedCount)
        assertTrue(peakConcurrency.get() <= 4, "Peak concurrency ${peakConcurrency.get()} exceeded 4")
        assertTrue(
            warnings.any { it.contains("icon-3.svg") },
            "Expected MineLog.w for failing icon, got: $warnings",
        )

        assertThrows(CancellationException::class.java) {
            runBlocking {
                BrandIconPreheater.preheatUris(
                    uris = listOf("file:///android_asset/icons/model/cancel.svg"),
                    dispatcher = Dispatchers.IO,
                    maxConcurrency = 4,
                ) {
                    throw CancellationException("job cancelled")
                }
            }
        }
    }
}
