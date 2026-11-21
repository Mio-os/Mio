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
package com.mine.minechat.core.designsystem.theme.color.contrast

import com.mine.minechat.core.designsystem.theme.color.utils.ColorUtils
import kotlin.math.abs
import kotlin.math.max

// 对比度工具：按两色的相对亮度（Y）计算 WCAG 对比度，或按目标对比度反求明度
object Contrast {
  // 对比度下限（两色相同）
  const val RATIO_MIN = 1.0

  // 对比度上限（黑白）
  const val RATIO_MAX = 21.0
  const val RATIO_30 = 3.0
  const val RATIO_45 = 4.5
  const val RATIO_70 = 7.0

  // 实际对比度与目标差距超过该值视为无法达成
  private const val CONTRAST_RATIO_EPSILON = 0.04

  // 色域映射容差：预留明度余量，保证显示空间量化后仍能达到目标对比度
  private const val LUMINANCE_GAMUT_MAP_TOLERANCE = 0.4

  // WCAG 对比度：(较亮 Y + 5) / (较暗 Y + 5)
  @JvmStatic
  fun ratioOfYs(y1: Double, y2: Double): Double {
    val lighter = max(y1, y2)
    val darker = if (lighter == y2) y1 else y2
    return (lighter + 5.0) / (darker + 5.0)
  }

  // 两个 HCT 明度（L*）之间的对比度
  @JvmStatic
  fun ratioOfTones(t1: Double, t2: Double): Double {
    return ratioOfYs(ColorUtils.yFromLstar(t1), ColorUtils.yFromLstar(t2))
  }

  // 求比 tone 更亮且达到目标对比度的明度，达不到返回 null
  @JvmStatic
  fun lighter(tone: Double, ratio: Double): Double? {
    if (tone < 0.0 || tone > 100.0) {
      return null
    }
    val darkY = ColorUtils.yFromLstar(tone)
    val lightY = ratio * (darkY + 5.0) - 5.0
    if (lightY < 0.0 || lightY > 100.0) {
      return null
    }
    val realContrast = ratioOfYs(lightY, darkY)
    val delta = abs(realContrast - ratio)
    if (realContrast < ratio && delta > CONTRAST_RATIO_EPSILON) {
      return null
    }

    val returnValue = ColorUtils.lstarFromY(lightY) + LUMINANCE_GAMUT_MAP_TOLERANCE
    return if (returnValue < 0.0 || returnValue > 100.0) {
      null
    } else {
      returnValue
    }
  }

  // 同 lighter，达不到时返回 100（不保证达到目标对比度）
  @JvmStatic
  fun lighterUnsafe(tone: Double, ratio: Double): Double {
    return lighter(tone, ratio) ?: 100.0
  }

  // 求比 tone 更暗且达到目标对比度的明度，达不到返回 null
  @JvmStatic
  fun darker(tone: Double, ratio: Double): Double? {
    if (tone < 0.0 || tone > 100.0) {
      return null
    }
    val lightY = ColorUtils.yFromLstar(tone)
    val darkY = (lightY + 5.0) / ratio - 5.0
    if (darkY < 0.0 || darkY > 100.0) {
      return null
    }
    val realContrast = ratioOfYs(lightY, darkY)
    val delta = abs(realContrast - ratio)
    if (realContrast < ratio && delta > CONTRAST_RATIO_EPSILON) {
      return null
    }

    // For information on 0.4 constant, see comment in lighter(tone, ratio).
    val returnValue = ColorUtils.lstarFromY(darkY) - LUMINANCE_GAMUT_MAP_TOLERANCE
    return if (returnValue < 0.0 || returnValue > 100.0) {
      null
    } else {
      returnValue
    }
  }

  // 同 darker，达不到时返回 0（不保证达到目标对比度）
  @JvmStatic
  fun darkerUnsafe(tone: Double, ratio: Double): Double {
    return darker(tone, ratio) ?: 0.0
  }
}
