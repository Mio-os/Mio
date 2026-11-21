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
package com.mine.minechat.core.designsystem.theme.color.score

import com.mine.minechat.core.designsystem.theme.color.hct.Hct
import com.mine.minechat.core.designsystem.theme.color.utils.MathUtils
import java.util.ArrayList
import java.util.Collections
import kotlin.math.floor
import kotlin.math.roundToInt

// 候选色打分：从大量量化色中剔除不适合做主题的颜色，并按适合度排序
object Score {
  private const val TARGET_CHROMA = 48.0 // A1 彩度
  private const val WEIGHT_PROPORTION = 0.7
  private const val WEIGHT_CHROMA_ABOVE = 0.3
  private const val WEIGHT_CHROMA_BELOW = 0.1
  private const val CUTOFF_CHROMA = 5.0
  private const val CUTOFF_EXCITED_PROPORTION = 0.01

  // 兜底色为 Google Blue
  @JvmStatic
  fun score(colorsToPopulation: Map<Int, Int>): List<Int> {
    return score(colorsToPopulation, 4, 0xff4285f4.toInt(), true)
  }

  @JvmStatic
  fun score(colorsToPopulation: Map<Int, Int>, desired: Int): List<Int> {
    return score(colorsToPopulation, desired, 0xff4285f4.toInt(), true)
  }

  @JvmStatic
  fun score(colorsToPopulation: Map<Int, Int>, desired: Int, fallbackColorArgb: Int): List<Int> {
    return score(colorsToPopulation, desired, fallbackColorArgb, true)
  }

  // 按颜色出现频次打分排序，返回最多 desired 个适合做主题的颜色（不足时用兜底色）
  @JvmStatic
  fun score(
    colorsToPopulation: Map<Int, Int>,
    desired: Int,
    fallbackColorArgb: Int,
    filter: Boolean,
  ): List<Int> {

    // 统计各色相的占比与总出现次数
    val colorsHct: MutableList<Hct> = ArrayList()
    val huePopulation = IntArray(360)
    var populationSum = 0.0
    for ((key, value) in colorsToPopulation) {
      val hct = Hct.fromInt(key)
      colorsHct.add(hct)
      val hue = floor(hct.hue).toInt()
      huePopulation[hue] += value
      populationSum += value.toDouble()
    }

    // 相邻 30° 切片内使用越多的色相权重越大
    val hueExcitedProportions = DoubleArray(360)
    for (hue in 0..359) {
      val proportion = huePopulation[hue] / populationSum
      for (i in hue - 14 until hue + 16) {
        val neighborHue = MathUtils.sanitizeDegreesInt(i)
        hueExcitedProportions[neighborHue] += proportion
      }
    }

    // 按占比与彩度打分，可选过滤低彩度/低占比的颜色
    val scoredHcts: MutableList<ScoredHCT> = ArrayList()
    for (hct in colorsHct) {
      val hue = MathUtils.sanitizeDegreesInt(hct.hue.roundToInt())
      val proportion = hueExcitedProportions[hue]
      if (filter && (hct.chroma < CUTOFF_CHROMA || proportion <= CUTOFF_EXCITED_PROPORTION)) {
        continue
      }
      val proportionScore = proportion * 100.0 * WEIGHT_PROPORTION
      val chromaWeight =
        if (hct.chroma < TARGET_CHROMA) WEIGHT_CHROMA_BELOW else WEIGHT_CHROMA_ABOVE
      val chromaScore = (hct.chroma - TARGET_CHROMA) * chromaWeight
      val score = proportionScore + chromaScore
      scoredHcts.add(ScoredHCT(hct, score))
    }
    // 高分优先
    Collections.sort(scoredHcts, ScoredComparator())

    // 从 90° 到 15° 逐档放宽色相差要求，尽量选出色相分布最分散的颜色
    val chosenColors: MutableList<Hct> = ArrayList()
    for (differenceDegrees in 90 downTo 15) {
      chosenColors.clear()
      for (entry in scoredHcts) {
        val hct = entry.hct
        var hasDuplicateHue = false
        for (chosenHct in chosenColors) {
          if (MathUtils.differenceDegrees(hct.hue, chosenHct.hue) < differenceDegrees) {
            hasDuplicateHue = true
            break
          }
        }
        if (!hasDuplicateHue) {
          chosenColors.add(hct)
        }
        if (chosenColors.size >= desired) {
          break
        }
      }
      if (chosenColors.size >= desired) {
        break
      }
    }
    val colors: MutableList<Int> = ArrayList()
    if (chosenColors.isEmpty()) {
      colors.add(fallbackColorArgb)
    }
    for (chosenHct in chosenColors) {
      colors.add(chosenHct.toInt())
    }
    return colors
  }

  private class ScoredHCT(val hct: Hct, val score: Double)

  private class ScoredComparator() : Comparator<ScoredHCT> {
    override fun compare(entry1: ScoredHCT, entry2: ScoredHCT): Int {
      return entry2.score.compareTo(entry1.score)
    }
  }
}
