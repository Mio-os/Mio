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
package com.mine.minechat.core.designsystem.theme.color.quantize

import com.mine.minechat.core.designsystem.theme.color.utils.ColorUtils

// K-Means 量化用的 L*a*b* 坐标转换器
class PointProviderLab : PointProvider {
  // ARGB → L*a*b* 三元组
  override fun fromInt(argb: Int): DoubleArray {
    val lab = ColorUtils.labFromArgb(argb)
    return doubleArrayOf(lab[0], lab[1], lab[2])
  }

  // 三元组 → ARGB
  override fun toInt(point: DoubleArray): Int {
    return ColorUtils.argbFromLab(point[0], point[1], point[2])
  }

  // 平方距离（省去开方，排序不变，逐像素热路径上的小优化）
  override fun distance(a: DoubleArray, b: DoubleArray): Double {
    val dL = a[0] - b[0]
    val dA = a[1] - b[1]
    val dB = a[2] - b[2]
    return dL * dL + dA * dA + dB * dB
  }
}
