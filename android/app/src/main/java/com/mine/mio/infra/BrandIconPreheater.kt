package com.mine.mio.infra

import android.content.Context
import coil3.ImageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.mine.mio.core.designsystem.component.BrandIconResolver
import com.mine.mio.core.designsystem.component.BrandIconType
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * 品牌 SVG 图标预解码器：基于编译期静态目录零 IO 解析活跃或高频默认模型/提供商 SVG，
 * 在 IO 线程受控并发预热进 Coil 3 `MemoryCache`，避免首次打开模型菜单或首屏时主线程解码抖动。
 */
object BrandIconPreheater {

    const val DEFAULT_MAX_PREHEAT_ICONS = 24

    private const val TAG = "BrandIconPreheater"
    private const val MAX_CONCURRENCY = 4
    private const val MIN_ICON_SIZE_PX = 16
    private const val ASSET_URI_PREFIX = "file:///android_asset/icons/"

    private val DEFAULT_MODEL_NAMES = listOf(
        "gpt-4o",
        "claude-sonnet",
        "gemini-2.5",
        "deepseek-chat",
        "qwen-max",
        "kimi-k2",
        "glm-4",
        "doubao",
        "grok-3",
        "llama-3",
        "minimax",
        "mistral",
    )

    private val DEFAULT_PROVIDER_NAMES = listOf(
        "openai",
        "anthropic",
        "google",
        "deepseek",
        "bailian",
        "moonshot",
        "zhipu",
        "doubao",
        "openrouter",
        "siliconcloud",
    )

    fun selectIconAssetUris(
        models: List<ModelInfo>,
        darkTheme: Boolean,
        maxCount: Int = DEFAULT_MAX_PREHEAT_ICONS,
    ): List<String> {
        if (maxCount <= 0) return emptyList()
        val uris = LinkedHashSet<String>(maxCount)

        fun tryAdd(type: BrandIconType, name: String): Boolean {
            if (uris.size >= maxCount) return false
            val asset = BrandIconResolver.resolveStatic(type, name, darkTheme) ?: return true
            uris.add("$ASSET_URI_PREFIX${type.dir}/${asset.fileName}")
            return uris.size < maxCount
        }

        if (models.isEmpty()) {
            val maxPairs = maxOf(DEFAULT_MODEL_NAMES.size, DEFAULT_PROVIDER_NAMES.size)
            for (index in 0 until maxPairs) {
                if (index < DEFAULT_MODEL_NAMES.size && !tryAdd(BrandIconType.Model, DEFAULT_MODEL_NAMES[index])) {
                    break
                }
                if (index < DEFAULT_PROVIDER_NAMES.size && !tryAdd(BrandIconType.Provider, DEFAULT_PROVIDER_NAMES[index])) {
                    break
                }
            }
            return uris.toList()
        }

        for (model in models) {
            if (!tryAdd(BrandIconType.Model, model.wireId)) break
            if (!tryAdd(BrandIconType.Provider, model.providerName)) break
        }
        return uris.toList()
    }

    suspend fun preheatToMemoryCache(
        context: Context,
        imageLoader: ImageLoader,
        models: List<ModelInfo>,
        darkTheme: Boolean,
        iconSizePx: Int,
        maxCount: Int = DEFAULT_MAX_PREHEAT_ICONS,
    ): Int {
        val uris = selectIconAssetUris(models = models, darkTheme = darkTheme, maxCount = maxCount)
        val clampedSizePx = iconSizePx.coerceAtLeast(MIN_ICON_SIZE_PX)
        return preheatUris(uris = uris) { uri ->
            val request = ImageRequest.Builder(context)
                .data(uri)
                .size(clampedSizePx)
                .build()
            when (val result = imageLoader.execute(request)) {
                is SuccessResult -> true
                is ErrorResult -> {
                    MineLog.w(TAG, "预解码品牌图标失败：$uri", result.throwable)
                    false
                }
            }
        }
    }

    internal suspend fun preheatUris(
        uris: List<String>,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
        maxConcurrency: Int = MAX_CONCURRENCY,
        decode: suspend (String) -> Boolean,
    ): Int {
        if (uris.isEmpty()) return 0
        return withContext(dispatcher) {
            val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
            coroutineScope {
                uris.map { uri ->
                    async {
                        semaphore.withPermit {
                            try {
                                if (decode(uri)) 1 else 0
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                MineLog.w(TAG, "预解码品牌图标异常：$uri", e)
                                0
                            }
                        }
                    }
                }.awaitAll().sum()
            }
        }
    }
}
