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

import com.mine.minechat.core.designsystem.theme.color.dynamiccolor.DynamicScheme.Platform
import com.mine.minechat.core.designsystem.theme.color.hct.Hct
import com.mine.minechat.core.designsystem.theme.color.palettes.TonalPalette

// 颜色规范接口：定义各规范版本（2021/2025/2026）之间可能有差异的全部颜色角色与算法
interface ColorSpec {
  // 全部可用规范版本
  enum class SpecVersion {
    SPEC_2021,
    SPEC_2025,
    SPEC_2026,
  }

  val primaryPaletteKeyColor: DynamicColor
  val secondaryPaletteKeyColor: DynamicColor
  val tertiaryPaletteKeyColor: DynamicColor
  val neutralPaletteKeyColor: DynamicColor
  val neutralVariantPaletteKeyColor: DynamicColor
  val errorPaletteKeyColor: DynamicColor

  val background: DynamicColor
  val onBackground: DynamicColor
  val surface: DynamicColor
  val surfaceDim: DynamicColor
  val surfaceBright: DynamicColor
  val surfaceContainerLowest: DynamicColor
  val surfaceContainerLow: DynamicColor
  val surfaceContainer: DynamicColor
  val surfaceContainerHigh: DynamicColor
  val surfaceContainerHighest: DynamicColor
  val onSurface: DynamicColor
  val surfaceVariant: DynamicColor
  val onSurfaceVariant: DynamicColor
  val inverseSurface: DynamicColor
  val inverseOnSurface: DynamicColor
  val outline: DynamicColor
  val outlineVariant: DynamicColor
  val shadow: DynamicColor
  val scrim: DynamicColor
  val surfaceTint: DynamicColor

  val primary: DynamicColor
  val primaryDim: DynamicColor?
  val onPrimary: DynamicColor
  val primaryContainer: DynamicColor
  val onPrimaryContainer: DynamicColor
  val inversePrimary: DynamicColor

  val secondary: DynamicColor
  val secondaryDim: DynamicColor?
  val onSecondary: DynamicColor
  val secondaryContainer: DynamicColor
  val onSecondaryContainer: DynamicColor

  val tertiary: DynamicColor
  val tertiaryDim: DynamicColor?
  val onTertiary: DynamicColor
  val tertiaryContainer: DynamicColor
  val onTertiaryContainer: DynamicColor

  val error: DynamicColor
  val errorDim: DynamicColor?
  val onError: DynamicColor
  val errorContainer: DynamicColor
  val onErrorContainer: DynamicColor

  val primaryFixed: DynamicColor
  val primaryFixedDim: DynamicColor
  val onPrimaryFixed: DynamicColor
  val onPrimaryFixedVariant: DynamicColor

  val secondaryFixed: DynamicColor
  val secondaryFixedDim: DynamicColor
  val onSecondaryFixed: DynamicColor
  val onSecondaryFixedVariant: DynamicColor

  val tertiaryFixed: DynamicColor
  val tertiaryFixedDim: DynamicColor
  val onTertiaryFixed: DynamicColor
  val onTertiaryFixedVariant: DynamicColor

  fun highestSurface(scheme: DynamicScheme): DynamicColor

  fun getHct(scheme: DynamicScheme, color: DynamicColor): Hct

  fun getTone(scheme: DynamicScheme, color: DynamicColor): Double

  fun getPrimaryPalette(
    variant: Variant,
    sourceColorHct: Hct,
    isDark: Boolean,
    platform: Platform,
    contrastLevel: Double,
  ): TonalPalette

  fun getSecondaryPalette(
    variant: Variant,
    sourceColorHct: Hct,
    isDark: Boolean,
    platform: Platform,
    contrastLevel: Double,
  ): TonalPalette

  fun getTertiaryPalette(
    variant: Variant,
    sourceColorHct: Hct,
    isDark: Boolean,
    platform: Platform,
    contrastLevel: Double,
  ): TonalPalette

  fun getNeutralPalette(
    variant: Variant,
    sourceColorHct: Hct,
    isDark: Boolean,
    platform: Platform,
    contrastLevel: Double,
  ): TonalPalette

  fun getNeutralVariantPalette(
    variant: Variant,
    sourceColorHct: Hct,
    isDark: Boolean,
    platform: Platform,
    contrastLevel: Double,
  ): TonalPalette

  fun getErrorPalette(
    variant: Variant,
    sourceColorHct: Hct,
    isDark: Boolean,
    platform: Platform,
    contrastLevel: Double,
  ): TonalPalette
}
