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

// 量化器的颜色空间抽象：让量化算法可换用不同色彩空间
interface PointProvider {
  // sRGB 颜色在该色彩空间下的分量
  fun fromInt(argb: Int): DoubleArray

  // 分量 → ARGB 颜色
  fun toInt(point: DoubleArray): Int

  // 两色的平方距离（delta E）
  fun distance(a: DoubleArray, b: DoubleArray): Double
}
