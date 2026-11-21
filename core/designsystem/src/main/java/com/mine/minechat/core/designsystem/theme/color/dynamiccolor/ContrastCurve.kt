/*
 * Copyright 2023 Google LLC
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

import com.mine.minechat.core.designsystem.theme.color.utils.MathUtils

// 对比度曲线：四个值分别对应对比度级别 -1 / 0 / 0.5 / 1，中间线性插值
class ContrastCurve(val low: Double, val normal: Double, val medium: Double, val high: Double) {
  // 取给定对比度级别对应的值
  fun get(contrastLevel: Double): Double {
    return when {
      contrastLevel <= -1.0 -> low
      contrastLevel < 0.0 -> MathUtils.lerp(low, normal, contrastLevel + 1.0)
      contrastLevel < 0.5 -> MathUtils.lerp(normal, medium, contrastLevel / 0.5)
      contrastLevel < 1.0 -> MathUtils.lerp(medium, high, (contrastLevel - 0.5) / 0.5)
      else -> high
    }
  }
}
