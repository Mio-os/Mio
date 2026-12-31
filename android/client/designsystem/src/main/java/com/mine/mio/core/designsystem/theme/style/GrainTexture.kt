package com.mine.mio.core.designsystem.theme.style

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Shader
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.mine.mio.core.designsystem.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.sqrt

// 噪点贴图资源值：一张贴图一个常量，配方引用它才准存在；
// 贴图物理位 = 本模块 drawable-nodpi/，命名前缀 bg_
data class GrainTexture(@DrawableRes val resId: Int)

// 贴图登记处：风格族新增贴图先在此登记，再在配方里引用
object GrainTextures {
    // 中性灰高斯噪点（128×128 平铺，softLight 中性 128）：MineSolid 风格的磨砂颗粒
    val softNoise = GrainTexture(R.drawable.bg_noise_soft)
}

internal const val MaxBakedGrainTiles = 24

private data class NoiseTileSource(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
)

private data class BakedGrainKey(
    val resId: Int,
    val baseColorArgb: Int,
    val alphaBucket: Int,
)

// 进程级缓存：原噪点像素只解码一次；按（贴图 + 底色 + 透明度）预烘焙 128×128 柔光平铺纹理（有界 LRU 防主题切换泄漏）。
private val noiseSourceCache = mutableMapOf<Int, NoiseTileSource>()
private val bakedGrainCache = object : LinkedHashMap<BakedGrainKey, ShaderBrush>(32, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<BakedGrainKey, ShaderBrush>?): Boolean =
        size > MaxBakedGrainTiles
}

internal fun sanitizeGrainAlpha(alpha: Float): Float =
    if (alpha.isFinite()) alpha.coerceIn(0f, 1f) else 0f

// 预烘焙「底色 + W3C Softlight 噪点」128×128 瓷砖 Brush，绘制期单次 BlendMode.SrcOver 平铺，
// 彻底消除移动端 TBDR GPU 每帧整气泡 BlendMode.Softlight 帧缓冲回读开销。
// 冷未命中时立即返回等色 SolidColor 并在 Dispatchers.Default 异步烘焙，杜绝主线程首帧解码与 16K 像素循环卡顿；
// 主题渐变动画期间中间色帧会自动取消未完成任务，不污染 LRU 缓存。
@Composable
internal fun rememberBakedGrainBrush(
    texture: GrainTexture,
    baseColor: Color,
    grainAlpha: Float,
): Brush {
    val context = LocalContext.current.applicationContext
    val baseArgb = baseColor.toArgb()
    val alphaBucket = (sanitizeGrainAlpha(grainAlpha) * 1_000f).roundToInt()
    val cached = remember(texture.resId, baseArgb, alphaBucket) {
        peekBakedGrainBrush(texture.resId, baseColor, grainAlpha)
    }
    if (cached != null) return cached
    var asyncBrush by remember(texture.resId, baseArgb, alphaBucket) {
        mutableStateOf<Brush>(SolidColor(baseColor))
    }
    LaunchedEffect(texture.resId, baseArgb, alphaBucket) {
        asyncBrush = withContext(Dispatchers.Default) {
            bakedGrainBrush(context, texture.resId, baseColor, grainAlpha)
        }
    }
    return asyncBrush
}

internal fun peekBakedGrainBrush(
    @DrawableRes resId: Int,
    baseColor: Color,
    grainAlpha: Float,
): ShaderBrush? {
    val clampedAlpha = sanitizeGrainAlpha(grainAlpha)
    val key = BakedGrainKey(
        resId = resId,
        baseColorArgb = baseColor.toArgb(),
        alphaBucket = (clampedAlpha * 1_000f).roundToInt(),
    )
    return synchronized(bakedGrainCache) { bakedGrainCache[key] }
}

internal fun prewarmGrainNoiseSource(
    context: Context,
    @DrawableRes resId: Int = GrainTextures.softNoise.resId,
) {
    loadNoiseTileSource(context, resId)
}

private fun loadNoiseTileSource(
    context: Context,
    @DrawableRes resId: Int,
): NoiseTileSource = synchronized(noiseSourceCache) {
    noiseSourceCache.getOrPut(resId) {
        val decoded = BitmapFactory.decodeResource(context.resources, resId)
        requireNotNull(decoded) { "噪点贴图解码失败: resId=$resId" }
        var argb: Bitmap? = null
        try {
            argb = if (decoded.config == Bitmap.Config.ARGB_8888) {
                decoded
            } else {
                decoded.copy(Bitmap.Config.ARGB_8888, false)
                    ?: error("噪点贴图转换 ARGB_8888 失败: resId=$resId")
            }
            val w = argb.width
            val h = argb.height
            val pixels = IntArray(w * h)
            argb.getPixels(pixels, 0, w, 0, 0, w, h)
            NoiseTileSource(w, h, pixels)
        } finally {
            if (argb != null && argb !== decoded) argb.recycle()
            decoded.recycle()
        }
    }
}

internal fun bakedGrainBrush(
    context: Context,
    @DrawableRes resId: Int,
    baseColor: Color,
    grainAlpha: Float,
): ShaderBrush {
    val clampedAlpha = sanitizeGrainAlpha(grainAlpha)
    val key = BakedGrainKey(
        resId = resId,
        baseColorArgb = baseColor.toArgb(),
        alphaBucket = (clampedAlpha * 1_000f).roundToInt(),
    )
    synchronized(bakedGrainCache) {
        bakedGrainCache[key]?.let { return it }
    }
    val source = loadNoiseTileSource(context, resId)
    val bakedPixels = bakeSoftlightGrainPixels(source.pixels, baseColor, clampedAlpha)
    val bakedBitmap = Bitmap.createBitmap(bakedPixels, source.width, source.height, Bitmap.Config.ARGB_8888)
    val candidate = ShaderBrush(BitmapShader(bakedBitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT))
    val winner = synchronized(bakedGrainCache) {
        bakedGrainCache.getOrPut(key) { candidate }
    }
    if (winner !== candidate) {
        bakedBitmap.recycle()
    }
    return winner
}

internal fun bakeSoftlightGrainPixels(
    noisePixels: IntArray,
    baseColor: Color,
    grainAlpha: Float,
): IntArray {
    val out = IntArray(noisePixels.size)
    // 严格从 toArgb() 解包 sRGB 通道，与缓存键 baseColor.toArgb() 完全一致。
    val baseArgb = baseColor.toArgb()
    val da = (baseArgb ushr 24) and 0xFF
    val dr = ((baseArgb ushr 16) and 0xFF) / 255f
    val dg = ((baseArgb ushr 8) and 0xFF) / 255f
    val db = (baseArgb and 0xFF) / 255f
    val alpha = sanitizeGrainAlpha(grainAlpha)
    for (i in noisePixels.indices) {
        val px = noisePixels[i]
        val na = ((px ushr 24) and 0xFF) / 255f
        val effAlpha = alpha * na
        val sr = ((px ushr 16) and 0xFF) / 255f
        val sg = ((px ushr 8) and 0xFF) / 255f
        val sb = (px and 0xFF) / 255f
        val inv = 1f - effAlpha
        val r = ((dr * inv + softlightChannel(dr, sr) * effAlpha) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((dg * inv + softlightChannel(dg, sg) * effAlpha) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((db * inv + softlightChannel(db, sb) * effAlpha) * 255f).roundToInt().coerceIn(0, 255)
        out[i] = (da shl 24) or (r shl 16) or (g shl 8) or b
    }
    return out
}

internal fun softlightChannel(d: Float, s: Float): Float = if (s <= 0.5f) {
    d - (1f - 2f * s) * d * (1f - d)
} else {
    val g = if (d <= 0.25f) ((16f * d - 12f) * d + 4f) * d else sqrt(d)
    d + (2f * s - 1f) * (g - d)
}

internal fun clearBakedGrainCacheForTest() {
    synchronized(bakedGrainCache) { bakedGrainCache.clear() }
}

internal fun bakedGrainCacheSizeForTest(): Int = synchronized(bakedGrainCache) {
    bakedGrainCache.size
}
