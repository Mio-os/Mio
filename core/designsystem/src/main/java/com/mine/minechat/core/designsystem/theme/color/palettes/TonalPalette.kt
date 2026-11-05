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
package com.mine.minechat.core.designsystem.theme.color.palettes

import com.mine.minechat.core.designsystem.theme.color.hct.Hct
import kotlin.math.abs
import kotlin.math.roundToInt

// 色调调色板：色相/彩度固定、明度可变的一组颜色（带缓存，单线程使用）
class TonalPalette
private constructor(
  // 色相（0..360）
  val hue: Double,
  // 彩度（0..~130，sRGB 色域内）
  val chroma: Double,
  // 从 T50 起第一个达到该彩度的颜色
  val keyColor: Hct,
) {
  var cache: MutableMap<Int, Int> = mutableMapOf()

  // 取指定明度（0..100）的 ARGB 颜色
  fun tone(tone: Int): Int {
    var color = cache[tone]
    if (color == null) {
      color =
        if (tone == 99 && Hct.isYellow(hue)) {
          averageArgb(tone(98), tone(100))
        } else {
          Hct.from(hue, chroma, tone.toDouble()).toInt()
        }
      cache[tone] = color
    }
    return color
  }

  // 取指定明度的颜色（HCT 形式）
  fun getHct(tone: Double): Hct {
    if (tone == 99.0 && Hct.isYellow(hue)) {
      return Hct.fromInt(tone(99))
    }
    return Hct.from(hue, chroma, tone)
  }

  private fun averageArgb(argb1: Int, argb2: Int): Int {
    val red1 = (argb1 ushr 16) and 0xff
    val green1 = (argb1 ushr 8) and 0xff
    val blue1 = argb1 and 0xff
    val red2 = (argb2 ushr 16) and 0xff
    val green2 = (argb2 ushr 8) and 0xff
    val blue2 = argb2 and 0xff
    val red = ((red1 + red2) / 2f).roundToInt()
    val green = ((green1 + green2) / 2f).roundToInt()
    val blue = ((blue1 + blue2) / 2f).roundToInt()
    return (255 shl 24) or ((red and 255) shl 16) or ((green and 255) shl 8) or (blue and 255)
  }

  // 关键色：代表调色板色相与彩度的颜色
  private class KeyColor(private val hue: Double, private val requestedChroma: Double) {
    // 明度→最大彩度缓存，避免重复 HCT 计算
    private val chromaCache: MutableMap<Int, Double> = mutableMapOf()

    // 从 T50 起找到第一个达到目标彩度的明度，返回关键色
    fun create(): Hct {
      // T50 平均可用彩度最大，以它为二分支点
      val pivotTone = 50
      val toneStepSize = 1
      // 允许略高于目标彩度的容差
      val epsilon = 0.01

      // 二分查找彩度最接近目标的明度
      var lowerTone = 0
      var upperTone = 100
      while (lowerTone < upperTone) {
        val midTone = (lowerTone + upperTone) / 2
        val isAscending = maxChroma(midTone) < maxChroma(midTone + toneStepSize)
        val sufficientChroma = maxChroma(midTone) >= requestedChroma - epsilon
        if (sufficientChroma) {
          // 两半区间都可能有答案，取离支点更近的一半
          if (abs((lowerTone - pivotTone).toDouble()) < abs((upperTone - pivotTone).toDouble())) {
            upperTone = midTone
          } else {
            if (lowerTone == midTone) {
              return Hct.from(hue, requestedChroma, lowerTone.toDouble())
            }
            lowerTone = midTone
          }
        } else {
          // 中点彩度不足，向彩度峰值方向收缩
          if (isAscending) {
            lowerTone = midTone + toneStepSize
          } else {
            upperTone = midTone
          }
        }
      }
      return Hct.from(hue, requestedChroma, lowerTone.toDouble())
    }

    // 求给定明度下的最大彩度
    private fun maxChroma(tone: Int): Double {
      return chromaCache.getOrPut(tone) { Hct.from(hue, MAX_CHROMA_VALUE, tone.toDouble()).chroma }
    }

    companion object {
      private const val MAX_CHROMA_VALUE = 200.0
    }
  }

  companion object {
    // 由 ARGB 颜色创建（沿用其色相与彩度）
    @JvmStatic
    fun fromInt(argb: Int): TonalPalette {
      return fromHct(Hct.fromInt(argb))
    }

    // 由 HCT 颜色创建
    @JvmStatic
    fun fromHct(hct: Hct): TonalPalette {
      return TonalPalette(hct.hue, hct.chroma, hct)
    }

    // 由色相与彩度创建
    @JvmStatic
    fun fromHueAndChroma(hue: Double, chroma: Double): TonalPalette {
      val keyColor = KeyColor(hue, chroma).create()
      return TonalPalette(hue, chroma, keyColor)
    }
  }
}
