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
package com.mine.minechat.core.designsystem.theme.color.hct

import com.mine.minechat.core.designsystem.theme.color.utils.ColorUtils
import kotlin.math.roundToInt

// HCT 颜色（色相/彩度/明度）：感知均匀的颜色系统，明度 L* 与对比度直接挂钩，供动态取色使用
class Hct private constructor(argb: Int) {
  var hue = 0.0
    private set

  var chroma = 0.0
    private set

  var tone = 0.0
    private set

  private var argb = 0

  init {
    setInternalState(argb)
  }

  fun toInt(): Int {
    return argb
  }

  // 设置色相（0..<360，越界自动校正；彩度可能因上限而降低）
  fun setHue(newHue: Double) {
    setInternalState(HctSolver.solveToInt(newHue, chroma, tone))
  }

  // 设置彩度（可能因当前色相/明度下的上限而降低）
  fun setChroma(newChroma: Double) {
    setInternalState(HctSolver.solveToInt(hue, newChroma, tone))
  }

  // 设置明度（0..100，越界自动校正；彩度可能降低）
  fun setTone(newTone: Double) {
    setInternalState(HctSolver.solveToInt(hue, chroma, newTone))
  }

  override fun toString(): String {
    return "HCT(${hue.roundToInt()}, ${chroma.roundToInt()}, ${tone.roundToInt()})"
  }

  // 把颜色换算到另一组观察条件下的外观
  fun inViewingConditions(vc: ViewingConditions): Hct {
    val cam16 = Cam16.fromInt(toInt())
    val viewedInVc = cam16.xyzInViewingConditions(vc, null)

    val recastInVc =
      Cam16.fromXyzInViewingConditions(
        viewedInVc[0],
        viewedInVc[1],
        viewedInVc[2],
        ViewingConditions.DEFAULT,
      )

    return from(recastInVc.hue, recastInVc.chroma, ColorUtils.lstarFromY(viewedInVc[1]))
  }

  private fun setInternalState(argb: Int) {
    this.argb = argb
    val cam = Cam16.fromInt(argb)
    hue = cam.hue
    chroma = cam.chroma
    tone = ColorUtils.lstarFromArgb(argb)
  }

  companion object {
    // 由色相/彩度/明度创建 HCT（默认观察条件）
    @JvmStatic
    fun from(hue: Double, chroma: Double, tone: Double): Hct {
      val argb = HctSolver.solveToInt(hue, chroma, tone)
      return Hct(argb)
    }

    // 由 ARGB 颜色创建 HCT
    @JvmStatic
    fun fromInt(argb: Int): Hct {
      return Hct(argb)
    }

    @JvmStatic
    fun isBlue(hue: Double): Boolean {
      return hue >= 250 && hue < 270
    }

    @JvmStatic
    fun isYellow(hue: Double): Boolean {
      return hue >= 105 && hue < 125
    }

    @JvmStatic
    fun isCyan(hue: Double): Boolean {
      return hue >= 170 && hue < 207
    }
  }
}
