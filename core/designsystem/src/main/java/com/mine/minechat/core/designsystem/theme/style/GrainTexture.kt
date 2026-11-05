package com.mine.minechat.core.designsystem.theme.style

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Shader
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.platform.LocalContext
import com.mine.minechat.core.designsystem.R

// 噪点贴图资源值：一张贴图一个常量，配方引用它才准存在；
// 贴图物理位 = 本模块 drawable-nodpi/，命名前缀 bg_
data class GrainTexture(@DrawableRes val resId: Int)

// 贴图登记处：风格族新增贴图先在此登记，再在配方里引用
object GrainTextures {
    // 中性灰高斯噪点（128×128 平铺，softLight 中性 128）：MineSolid 风格的磨砂颗粒
    val softNoise = GrainTexture(R.drawable.bg_noise_soft)
}

// 进程级 Brush 缓存：一张贴图只解码、建 shader 一次（组合/绘制均主线程访问，无并发）。
private val brushCache = mutableMapOf<Int, ShaderBrush>()

// 取噪点 Brush（BitmapShader REPEAT 平铺，颗粒粒度跨密度恒定）；组合期调用，进程级缓存
@Composable
internal fun rememberGrainBrush(texture: GrainTexture): ShaderBrush {
    val context = LocalContext.current
    return remember(texture.resId) { grainBrush(context, texture.resId) }
}

internal fun grainBrush(context: Context, @DrawableRes resId: Int): ShaderBrush =
    brushCache.getOrPut(resId) {
        val bitmap = BitmapFactory.decodeResource(context.resources, resId)
        requireNotNull(bitmap) { "噪点贴图解码失败: resId=$resId" }
        ShaderBrush(BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT))
    }
