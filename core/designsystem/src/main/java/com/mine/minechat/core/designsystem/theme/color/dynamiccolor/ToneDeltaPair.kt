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

// 两个 DynamicColor 之间的明度差约束：用于无背景/前景关系但需要保持明度距离的配对色
data class ToneDeltaPair(
  val roleA: DynamicColor,
  val roleB: DynamicColor,
  val delta: Double,
  val polarity: TonePolarity,
  val stayTogether: Boolean = true,
  val constraint: DeltaConstraint = DeltaConstraint.EXACT,
) {
  // 明度差约束的满足方式：恰好 / 至多 / 至少 delta
  enum class DeltaConstraint {
    // roleA 与 roleB 的明度差恰为 delta
    EXACT,
    // 明度差至多 delta
    NEARER,
    // 明度差至少 delta
    FARTHER,
  }

  // 两个颜色间的明度关系（relative_* 随明暗模式反转）
  enum class TonePolarity {
    // roleA 恒比 roleB 暗
    DARKER,
    // roleA 恒比 roleB 亮
    LIGHTER,
    // 亮色模式下 roleA 更暗，暗色模式下更亮
    RELATIVE_DARKER,
    // 亮色模式下 roleA 更亮，暗色模式下更暗
    RELATIVE_LIGHTER,
  }
}
