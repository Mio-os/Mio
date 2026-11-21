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
package com.mine.minechat.core.designsystem.theme.color.temperature

import com.mine.minechat.core.designsystem.theme.color.hct.Hct
import com.mine.minechat.core.designsystem.theme.color.utils.ColorUtils
import com.mine.minechat.core.designsystem.theme.color.utils.MathUtils
import java.util.ArrayList
import java.util.Collections
import java.util.HashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

// 色温理论工具：基于输入色计算互补色/类似色，结果懒加载缓存
class TemperatureCache(val input: Hct) {
  private var _precomputedComplement: Hct? = null
  private var _precomputedHctsByTemp: List<Hct>? = null
  private var _precomputedHctsByHue: List<Hct>? = null
  private var _precomputedTempsByHct: Map<Hct, Double>? = null

  // 输入色的互补色（色轮另一侧、冷暖气分位相反的颜色）
  val complement: Hct
    get() {
      if (_precomputedComplement != null) {
        return _precomputedComplement!!
      }
      val coldestHue = coldest.hue
      val coldestTemp = tempsByHct[coldest]!!
      val warmestHue = warmest.hue
      val warmestTemp = tempsByHct[warmest]!!
      val range = warmestTemp - coldestTemp
      val startHueIsColdestToWarmest = isBetween(input.hue, coldestHue, warmestHue)
      val startHue = if (startHueIsColdestToWarmest) warmestHue else coldestHue
      val endHue = if (startHueIsColdestToWarmest) coldestHue else warmestHue
      val directionOfRotation = 1.0
      var smallestError = 1000.0
      var answer = hctsByHue[input.hue.roundToInt()]
      val complementRelativeTemp = 1.0 - getRelativeTemperature(input)
      var hueAddend = 0.0
      while (hueAddend <= 360.0) {
        val hue = MathUtils.sanitizeDegreesDouble(startHue + directionOfRotation * hueAddend)
        if (!isBetween(hue, startHue, endHue)) {
          hueAddend += 1.0
          continue
        }
        val possibleAnswer = hctsByHue[hue.roundToInt()]
        val relativeTemp = (tempsByHct[possibleAnswer]!! - coldestTemp) / range
        val error = abs(complementRelativeTemp - relativeTemp)
        if (error < smallestError) {
          smallestError = error
          answer = possibleAnswer
        }
        hueAddend += 1.0
      }
      _precomputedComplement = answer
      return _precomputedComplement!!
    }

  // 取 5 个与输入色搭配良好的类似色
  fun getAnalogousColors(): List<Hct> {
    return getAnalogousColors(5, 12)
  }

  // 取色相不同、色温等距的一组类似色（count 含输入色，divisions 为色轮分段数）
  fun getAnalogousColors(count: Int, divisions: Int): List<Hct> {
    // The starting hue is the hue of the input color.
    val startHue = input.hue.roundToInt()
    val startHct = hctsByHue[startHue]
    var lastTemp = getRelativeTemperature(startHct)
    val allColors: MutableList<Hct> = ArrayList()
    allColors.add(startHct)
    var absoluteTotalTempDelta = 0f
    for (i in 0..359) {
      val hue = MathUtils.sanitizeDegreesInt(startHue + i)
      val hct = hctsByHue[hue]
      val temp = getRelativeTemperature(hct)
      val tempDelta = abs(temp - lastTemp)
      lastTemp = temp
      absoluteTotalTempDelta += tempDelta.toFloat()
    }
    var hueAddend = 1
    val tempStep = absoluteTotalTempDelta / divisions.toDouble()
    var totalTempDelta = 0.0
    lastTemp = getRelativeTemperature(startHct)
    while (allColors.size < divisions) {
      val hue = MathUtils.sanitizeDegreesInt(startHue + hueAddend)
      val hct = hctsByHue[hue]
      val temp = getRelativeTemperature(hct)
      val tempDelta = abs(temp - lastTemp)
      totalTempDelta += tempDelta
      var desiredTotalTempDeltaForIndex = allColors.size * tempStep
      var indexSatisfied = totalTempDelta >= desiredTotalTempDeltaForIndex
      var indexAddend = 1
      // 同一色相可重复入选，保证黑白这类无类似色的颜色也有输出
      while (indexSatisfied && allColors.size < divisions) {
        allColors.add(hct)
        desiredTotalTempDeltaForIndex = (allColors.size + indexAddend) * tempStep
        indexSatisfied = totalTempDelta >= desiredTotalTempDeltaForIndex
        indexAddend++
      }
      lastTemp = temp
      hueAddend++
      if (hueAddend > 360) {
        while (allColors.size < divisions) {
          allColors.add(hct)
        }
        break
      }
    }
    val answers: MutableList<Hct> = ArrayList()
    answers.add(input)
    val ccwCount = floor(((count - 1.0) / 2.0)).toInt()
    for (i in 1 until ccwCount + 1) {
      var index = 0 - i
      while (index < 0) {
        index = allColors.size + index
      }
      if (index >= allColors.size) {
        index %= allColors.size
      }
      answers.add(0, allColors[index])
    }
    val cwCount = count - ccwCount - 1
    for (i in 1 until cwCount + 1) {
      var index = i
      while (index < 0) {
        index = allColors.size + index
      }
      if (index >= allColors.size) {
        index %= allColors.size
      }
      answers.add(allColors[index])
    }
    return answers
  }

  // 相对色温（0..1）：相对同彩度同明度全部颜色的冷暖位置
  fun getRelativeTemperature(hct: Hct): Double {
    val range = tempsByHct[warmest]!! - tempsByHct[coldest]!!
    val differenceFromColdest = tempsByHct[hct]!! - tempsByHct[coldest]!!
    // 冷暖极值无温差（如 T100 只有白色）时返回 0.5
    return if (range == 0.0) {
      0.5
    } else {
      differenceFromColdest / range
    }
  }

  // 同彩度同明度中最冷的颜色
  private val coldest: Hct
    get() = hctsByTemp[0]

  // 同彩度同明度的全部颜色，按色相排序（下标即色相）
  private val hctsByHue: List<Hct>
    get() {
      if (_precomputedHctsByHue != null) {
        return _precomputedHctsByHue!!
      }
      val hcts: MutableList<Hct> = ArrayList()
      var hue = 0.0
      while (hue <= 360.0) {
        val colorAtHue = Hct.from(hue, input.chroma, input.tone)
        hcts.add(colorAtHue)
        hue += 1.0
      }
      val unmodifiableList = Collections.unmodifiableList(hcts)
      _precomputedHctsByHue = unmodifiableList
      return unmodifiableList
    }

  // 同彩度同明度的全部颜色，按色温从冷到暖排序
  private val hctsByTemp: List<Hct>
    get() {
      if (_precomputedHctsByTemp != null) {
        return _precomputedHctsByTemp!!
      }
      val hcts: MutableList<Hct> = ArrayList(hctsByHue)
      hcts.add(input)
      hcts.sortWith(compareBy { tempsByHct[it]!! })
      _precomputedHctsByTemp = hcts
      return hcts
    }

  // 各 HCT 对应的原始色温值
  private val tempsByHct: Map<Hct, Double>
    get() {
      if (_precomputedTempsByHct != null) {
        return _precomputedTempsByHct!!
      }
      val allHcts: MutableList<Hct> = ArrayList(hctsByHue)
      allHcts.add(input)
      val temperaturesByHct: MutableMap<Hct, Double> = HashMap()
      for (hct in allHcts) {
        temperaturesByHct[hct] = rawTemperature(hct)
      }
      _precomputedTempsByHct = temperaturesByHct
      return temperaturesByHct
    }

  // 同彩度同明度中最暖的颜色
  private val warmest: Hct
    get() = hctsByTemp[hctsByTemp.size - 1]

  companion object {
    // 冷暖因子：负值为冷色，正值为暖色（Ou/Woodcock/Wright 算法，Lab/LCH 空间）
    fun rawTemperature(color: Hct): Double {
      val lab = ColorUtils.labFromArgb(color.toInt())
      val hue = MathUtils.sanitizeDegreesDouble(Math.toDegrees(atan2(lab[2], lab[1])))
      val chroma = hypot(lab[1], lab[2])
      return -0.5 +
        0.02 * chroma.pow(1.07) * cos(Math.toRadians(MathUtils.sanitizeDegreesDouble(hue - 50.0)))
    }

    // 判断角度是否在 a..b 之间（顺时针方向）
    private fun isBetween(angle: Double, a: Double, b: Double): Boolean {
      return if (a < b) {
        a <= angle && angle <= b
      } else {
        a <= angle || angle <= b
      }
    }
  }
}
