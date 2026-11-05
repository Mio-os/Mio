/*
 * Copyright 2022 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.mine.minechat.core.designsystem.theme.color.dynamiccolor

import com.mine.minechat.core.designsystem.theme.color.contrast.Contrast
import com.mine.minechat.core.designsystem.theme.color.dynamiccolor.ColorSpec.SpecVersion
import com.mine.minechat.core.designsystem.theme.color.hct.Hct
import com.mine.minechat.core.designsystem.theme.color.palettes.TonalPalette
import kotlin.math.abs
import kotlin.math.roundToInt

// 动态颜色：按 DynamicScheme（明暗模式/对比度级别等 UI 状态）自动调整自身的颜色定义
data class DynamicColor(
  val name: String,
  val palette: (DynamicScheme) -> TonalPalette,
  val isBackground: Boolean = false,
  val chromaMultiplier: ((DynamicScheme) -> Double)? = null,
  val background: ((DynamicScheme) -> DynamicColor?)? = null,
  val tone: (DynamicScheme) -> Double = getInitialToneFromBackground(background),
  val secondBackground: ((DynamicScheme) -> DynamicColor?)? = null,
  val contrastCurve: ((DynamicScheme) -> ContrastCurve?)? = null,
  val toneDeltaPair: ((DynamicScheme) -> ToneDeltaPair?)? = null,
  val opacity: ((DynamicScheme) -> Double?)? = null,
) {
  init {
    if (background == null && secondBackground != null) {
      throw IllegalArgumentException(
        "Color $name has secondBackground defined, but background is not defined."
      )
    }
    if (background == null && contrastCurve != null) {
      throw IllegalArgumentException(
        "Color $name has contrastCurve defined, but background is not defined."
      )
    }
    if (background != null && contrastCurve == null) {
      throw IllegalArgumentException(
        "Color $name has background defined, but contrastCurve is not defined."
      )
    }
  }

  private val hctCache = mutableMapOf<DynamicScheme, Hct>()

  // 按方案解析出的 ARGB 颜色值（含透明度处理）
  fun getArgb(scheme: DynamicScheme): Int {
    val argb = getHct(scheme).toInt()
    val opacityPercentage = opacity?.invoke(scheme)
    return if (opacityPercentage == null) {
      argb
    } else {
      val alpha = (opacityPercentage * 255).roundToInt().coerceIn(0, 255)
      (argb and 0x00ffffff) or (alpha shl 24)
    }
  }

  // 按方案解析出的 HCT 颜色（带缓存）
  fun getHct(scheme: DynamicScheme): Hct {
    val cachedAnswer = hctCache[scheme]
    if (cachedAnswer != null) {
      return cachedAnswer
    }
    val answer = ColorSpecs.get(scheme.specVersion).getHct(scheme, this)
    if (hctCache.size > 4) {
      hctCache.clear()
    }
    hctCache[scheme] = answer
    return answer
  }

  // 按方案解析出的 HCT 明度（0..100）
  fun getTone(scheme: DynamicScheme): Double {
    return ColorSpecs.get(scheme.specVersion).getTone(scheme, this)
  }

  companion object {
    // 由 hex 颜色创建无背景的 DynamicColor（不支持对比度调整）
    @JvmStatic
    fun fromArgb(name: String, argb: Int): DynamicColor {
      val hct = Hct.fromInt(argb)
      val palette = TonalPalette.fromInt(argb)
      return DynamicColor(name = name, palette = { palette }, tone = { hct.tone })
    }

    // 给定背景明度，求尽量接近目标对比度的前景明度
    @JvmStatic
    fun foregroundTone(bgTone: Double, ratio: Double): Double {
      val lighterTone = Contrast.lighterUnsafe(bgTone, ratio)
      val darkerTone = Contrast.darkerUnsafe(bgTone, ratio)
      val lighterRatio = Contrast.ratioOfTones(lighterTone, bgTone)
      val darkerRatio = Contrast.ratioOfTones(darkerTone, bgTone)
      val preferLighter = tonePrefersLightForeground(bgTone)
      if (preferLighter) {
        // 两侧都达不到目标对比度且差距可忽略时，优先取亮色，避免瞬间变黑
        val negligibleDifference =
          abs(lighterRatio - darkerRatio) < 0.1 && lighterRatio < ratio && darkerRatio < ratio
        return if (lighterRatio >= ratio || lighterRatio >= darkerRatio || negligibleDifference) {
          lighterTone
        } else {
          darkerTone
        }
      } else {
        return if (darkerRatio >= ratio || darkerRatio >= lighterRatio) darkerTone else lighterTone
      }
    }

    // 明度接近可用白前景时，下调到能保证白色 4.5 对比度的明度
    @JvmStatic
    fun enableLightForeground(tone: Double): Double {
      return if (tonePrefersLightForeground(tone) && !toneAllowsLightForeground(tone)) {
        49.0
      } else {
        tone
      }
    }

    // 明度低于 60 时人们偏好白色前景（T60 排除以保证单色方案的连续性）
    @JvmStatic
    fun tonePrefersLightForeground(tone: Double): Boolean {
      return tone.roundToInt() < 60
    }

    // 明度 ≤49 时白色总能达到 4.5 对比度
    @JvmStatic
    fun toneAllowsLightForeground(tone: Double): Boolean {
      return tone.roundToInt() <= 49
    }

    @JvmStatic
    fun getInitialToneFromBackground(
      background: ((DynamicScheme) -> DynamicColor?)?
    ): (DynamicScheme) -> Double {
      if (background == null) {
        return { 50.0 }
      }
      return { scheme -> background(scheme)?.getTone(scheme) ?: 50.0 }
    }
  }
}

fun DynamicColor.extendSpecVersion(
  specVersion: SpecVersion,
  extendedColor: DynamicColor,
): DynamicColor {
  validateExtendedColor(specVersion, extendedColor)
  return copy(
    palette = { scheme ->
      (if (scheme.specVersion >= specVersion) extendedColor.palette else this.palette).invoke(
        scheme
      )
    },
    tone = { scheme ->
      (if (scheme.specVersion >= specVersion) extendedColor.tone else this.tone).invoke(scheme)
    },
    chromaMultiplier = { scheme ->
      (if (scheme.specVersion >= specVersion) {
          extendedColor.chromaMultiplier
        } else {
          this.chromaMultiplier
        })
        ?.invoke(scheme) ?: 1.0
    },
    background = { scheme ->
      (if (scheme.specVersion >= specVersion) extendedColor.background else this.background)
        ?.invoke(scheme)
    },
    secondBackground = { scheme ->
      (if (scheme.specVersion >= specVersion) {
          extendedColor.secondBackground
        } else {
          this.secondBackground
        })
        ?.invoke(scheme)
    },
    contrastCurve = { scheme ->
      (if (scheme.specVersion >= specVersion) extendedColor.contrastCurve else this.contrastCurve)
        ?.invoke(scheme)
    },
    toneDeltaPair = { scheme ->
      (if (scheme.specVersion >= specVersion) extendedColor.toneDeltaPair else this.toneDeltaPair)
        ?.invoke(scheme)
    },
    opacity = { scheme ->
      (if (scheme.specVersion >= specVersion) extendedColor.opacity else this.opacity)?.invoke(
        scheme
      )
    },
  )
}

private fun DynamicColor.validateExtendedColor(
  specVersion: SpecVersion,
  extendedColor: DynamicColor,
) {
  require(this.name == extendedColor.name) {
    "Attempting to extend color $name with color ${extendedColor.name} of different name for spec version $specVersion."
  }
  require(this.isBackground == extendedColor.isBackground) {
    "Attempting to extend color $name as a ${if (isBackground) "background" else "foreground"} with color ${extendedColor.name} as a ${if (extendedColor.isBackground) "background" else "foreground"} for spec version $specVersion."
  }
}
