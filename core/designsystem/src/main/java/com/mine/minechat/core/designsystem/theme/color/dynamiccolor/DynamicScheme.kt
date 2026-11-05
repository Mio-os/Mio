/*
 * Copyright 2025 Google LLC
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

import com.mine.minechat.core.designsystem.theme.color.dynamiccolor.ColorSpec.SpecVersion
import com.mine.minechat.core.designsystem.theme.color.hct.Hct
import com.mine.minechat.core.designsystem.theme.color.palettes.TonalPalette
import com.mine.minechat.core.designsystem.theme.color.utils.MathUtils
import java.text.DecimalFormat
import java.util.Locale
import kotlin.math.min

// 动态配色方案：源色 + 主题变体 + 明暗模式 + 对比度级别 + 六个色调调色板
open class DynamicScheme(
  // 源色（HCT）
  val sourceColorHctList: List<Hct>,
  // 主题变体
  val variant: Variant,
  // 是否深色模式
  val isDark: Boolean,
  // 对比度级别：-1 最低 / 0 标准 / 1 最高
  val contrastLevel: Double,
  // 目标平台
  val platform: Platform = DEFAULT_PLATFORM,
  // 规范版本
  specVersion: SpecVersion = DEFAULT_SPEC_VERSION,
  val primaryPalette: TonalPalette,
  val secondaryPalette: TonalPalette,
  val tertiaryPalette: TonalPalette,
  val neutralPalette: TonalPalette,
  val neutralVariantPalette: TonalPalette,
  val errorPalette: TonalPalette,
) {

  // 单源色便捷构造
  constructor(
    sourceColorHct: Hct,
    variant: Variant,
    isDark: Boolean,
    contrastLevel: Double,
    platform: Platform = DEFAULT_PLATFORM,
    specVersion: SpecVersion = DEFAULT_SPEC_VERSION,
    primaryPalette: TonalPalette,
    secondaryPalette: TonalPalette,
    tertiaryPalette: TonalPalette,
    neutralPalette: TonalPalette,
    neutralVariantPalette: TonalPalette,
    errorPalette: TonalPalette,
  ) : this(
    listOf(sourceColorHct),
    variant,
    isDark,
    contrastLevel,
    platform,
    specVersion,
    primaryPalette,
    secondaryPalette,
    tertiaryPalette,
    neutralPalette,
    neutralVariantPalette,
    errorPalette,
  )

  val specVersion: SpecVersion

  init {
    require(sourceColorHctList.isNotEmpty()) { "sourceColorHctList cannot be empty" }
    this.specVersion = maybeFallbackSpecVersion(specVersion, variant)
  }

  // 首个源色（HCT）
  val sourceColorHct: Hct = sourceColorHctList.first()

  // 首个源色（ARGB）
  val sourceColorArgb: Int = sourceColorHct.toInt()

  // 目标平台
  enum class Platform {
    PHONE,
    WATCH,
  }

  fun getHct(dynamicColor: DynamicColor): Hct {
    return dynamicColor.getHct(this)
  }

  fun getArgb(dynamicColor: DynamicColor): Int {
    return dynamicColor.getArgb(this)
  }

  override fun toString(): String {
    val mode = if (isDark) "dark" else "light"
    val platformName = platform.name.lowercase(Locale.ENGLISH)
    val contrast = DecimalFormat("0.0").format(contrastLevel)
    val extraColors =
      if (sourceColorHctList.size <= 1) {
        ""
      } else {
        "sourceColorHctList=[${sourceColorHctList.joinToString(", ") { it.toString() }}], "
      }
    return "Scheme: variant=${variant.name}, mode=$mode, platform=$platformName, " +
      "contrastLevel=$contrast, seed=$sourceColorHct, ${extraColors}specVersion=$specVersion"
  }

  private val dynamicColors = MaterialDynamicColors()

  val primaryPaletteKeyColor: Int
    get() = getArgb(dynamicColors.primaryPaletteKeyColor)

  val secondaryPaletteKeyColor: Int
    get() = getArgb(dynamicColors.secondaryPaletteKeyColor)

  val tertiaryPaletteKeyColor: Int
    get() = getArgb(dynamicColors.tertiaryPaletteKeyColor)

  val neutralPaletteKeyColor: Int
    get() = getArgb(dynamicColors.neutralPaletteKeyColor)

  val neutralVariantPaletteKeyColor: Int
    get() = getArgb(dynamicColors.neutralVariantPaletteKeyColor)

  val background: Int
    get() = getArgb(dynamicColors.background)

  val onBackground: Int
    get() = getArgb(dynamicColors.onBackground)

  val surface: Int
    get() = getArgb(dynamicColors.surface)

  val surfaceDim: Int
    get() = getArgb(dynamicColors.surfaceDim)

  val surfaceBright: Int
    get() = getArgb(dynamicColors.surfaceBright)

  val surfaceContainerLowest: Int
    get() = getArgb(dynamicColors.surfaceContainerLowest)

  val surfaceContainerLow: Int
    get() = getArgb(dynamicColors.surfaceContainerLow)

  val surfaceContainer: Int
    get() = getArgb(dynamicColors.surfaceContainer)

  val surfaceContainerHigh: Int
    get() = getArgb(dynamicColors.surfaceContainerHigh)

  val surfaceContainerHighest: Int
    get() = getArgb(dynamicColors.surfaceContainerHighest)

  val onSurface: Int
    get() = getArgb(dynamicColors.onSurface)

  val surfaceVariant: Int
    get() = getArgb(dynamicColors.surfaceVariant)

  val onSurfaceVariant: Int
    get() = getArgb(dynamicColors.onSurfaceVariant)

  val inverseSurface: Int
    get() = getArgb(dynamicColors.inverseSurface)

  val inverseOnSurface: Int
    get() = getArgb(dynamicColors.inverseOnSurface)

  val outline: Int
    get() = getArgb(dynamicColors.outline)

  val outlineVariant: Int
    get() = getArgb(dynamicColors.outlineVariant)

  val shadow: Int
    get() = getArgb(dynamicColors.shadow)

  val scrim: Int
    get() = getArgb(dynamicColors.scrim)

  val surfaceTint: Int
    get() = getArgb(dynamicColors.surfaceTint)

  val primary: Int
    get() = getArgb(dynamicColors.primary)

  val onPrimary: Int
    get() = getArgb(dynamicColors.onPrimary)

  val primaryContainer: Int
    get() = getArgb(dynamicColors.primaryContainer)

  val onPrimaryContainer: Int
    get() = getArgb(dynamicColors.onPrimaryContainer)

  val inversePrimary: Int
    get() = getArgb(dynamicColors.inversePrimary)

  val secondary: Int
    get() = getArgb(dynamicColors.secondary)

  val onSecondary: Int
    get() = getArgb(dynamicColors.onSecondary)

  val secondaryContainer: Int
    get() = getArgb(dynamicColors.secondaryContainer)

  val onSecondaryContainer: Int
    get() = getArgb(dynamicColors.onSecondaryContainer)

  val tertiary: Int
    get() = getArgb(dynamicColors.tertiary)

  val onTertiary: Int
    get() = getArgb(dynamicColors.onTertiary)

  val tertiaryContainer: Int
    get() = getArgb(dynamicColors.tertiaryContainer)

  val onTertiaryContainer: Int
    get() = getArgb(dynamicColors.onTertiaryContainer)

  val error: Int
    get() = getArgb(dynamicColors.error)

  val onError: Int
    get() = getArgb(dynamicColors.onError)

  val errorContainer: Int
    get() = getArgb(dynamicColors.errorContainer)

  val onErrorContainer: Int
    get() = getArgb(dynamicColors.onErrorContainer)

  val primaryFixed: Int
    get() = getArgb(dynamicColors.primaryFixed)

  val primaryFixedDim: Int
    get() = getArgb(dynamicColors.primaryFixedDim)

  val onPrimaryFixed: Int
    get() = getArgb(dynamicColors.onPrimaryFixed)

  val onPrimaryFixedVariant: Int
    get() = getArgb(dynamicColors.onPrimaryFixedVariant)

  val secondaryFixed: Int
    get() = getArgb(dynamicColors.secondaryFixed)

  val secondaryFixedDim: Int
    get() = getArgb(dynamicColors.secondaryFixedDim)

  val onSecondaryFixed: Int
    get() = getArgb(dynamicColors.onSecondaryFixed)

  val onSecondaryFixedVariant: Int
    get() = getArgb(dynamicColors.onSecondaryFixedVariant)

  val tertiaryFixed: Int
    get() = getArgb(dynamicColors.tertiaryFixed)

  val tertiaryFixedDim: Int
    get() = getArgb(dynamicColors.tertiaryFixedDim)

  val onTertiaryFixed: Int
    get() = getArgb(dynamicColors.onTertiaryFixed)

  val onTertiaryFixedVariant: Int
    get() = getArgb(dynamicColors.onTertiaryFixedVariant)

  companion object {
    val DEFAULT_SPEC_VERSION = SpecVersion.SPEC_2021
    val DEFAULT_PLATFORM = Platform.PHONE

    @JvmStatic
    fun from(other: DynamicScheme, isDark: Boolean): DynamicScheme {
      return from(other, isDark, other.contrastLevel)
    }

    @JvmStatic
    fun from(other: DynamicScheme, isDark: Boolean, contrastLevel: Double): DynamicScheme {
      return DynamicScheme(
        other.sourceColorHctList,
        other.variant,
        isDark,
        contrastLevel,
        other.platform,
        other.specVersion,
        other.primaryPalette,
        other.secondaryPalette,
        other.tertiaryPalette,
        other.neutralPalette,
        other.neutralVariantPalette,
        other.errorPalette,
      )
    }

    // 按色相分段取值：源色色相落在 [breakpoints[i], breakpoints[i+1]) 时返回 hues[i]
    @JvmStatic
    fun getPiecewiseValue(
      sourceColorHct: Hct,
      hueBreakpoints: DoubleArray,
      hues: DoubleArray,
    ): Double {
      val size = min(hueBreakpoints.size - 1, hues.size)
      val sourceHue = sourceColorHct.hue
      for (i in 0 until size) {
        if (sourceHue >= hueBreakpoints[i] && sourceHue < hueBreakpoints[i + 1]) {
          return MathUtils.sanitizeDegreesDouble(hues[i])
        }
      }
      return sourceHue
    }

    // 按色相分段旋转：源色色相落在某分段时叠加对应旋转量
    @JvmStatic
    fun getRotatedHue(
      sourceColorHct: Hct,
      hueBreakpoints: DoubleArray,
      rotations: DoubleArray,
    ): Double {
      var rotation = getPiecewiseValue(sourceColorHct, hueBreakpoints, rotations)
      if (min(hueBreakpoints.size - 1, rotations.size) <= 0) {
        rotation = 0.0
      }
      return MathUtils.sanitizeDegreesDouble(sourceColorHct.hue + rotation)
    }

    // 变体不支持给定规范版本时回退到可用版本
    private fun maybeFallbackSpecVersion(specVersion: SpecVersion, variant: Variant): SpecVersion {
      if (variant == Variant.CMF) {
        return specVersion
      }
      if (
        variant == Variant.EXPRESSIVE ||
          variant == Variant.VIBRANT ||
          variant == Variant.TONAL_SPOT ||
          variant == Variant.NEUTRAL
      ) {
        return if (specVersion == SpecVersion.SPEC_2026) SpecVersion.SPEC_2025 else specVersion
      }
      return SpecVersion.SPEC_2021
    }
  }
}
