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

package com.mine.minechat.core.designsystem.theme.color.blend

import com.mine.minechat.core.designsystem.theme.color.hct.Cam16
import com.mine.minechat.core.designsystem.theme.color.hct.Hct
import com.mine.minechat.core.designsystem.theme.color.utils.ColorUtils
import com.mine.minechat.core.designsystem.theme.color.utils.MathUtils
import kotlin.math.min

// HCT / CAM16 颜色混合工具
object Blend {
  // 把设计色色相向主题色偏移（最多 15°），保持原色可辨识
  @JvmStatic
  fun harmonize(designColor: Int, sourceColor: Int): Int {
    val fromHct = Hct.fromInt(designColor)
    val toHct = Hct.fromInt(sourceColor)
    val differenceDegrees = MathUtils.differenceDegrees(fromHct.hue, toHct.hue)
    val rotationDegrees = min(differenceDegrees * 0.5, 15.0)
    val outputHue =
      MathUtils.sanitizeDegreesDouble(
        fromHct.hue + rotationDegrees * MathUtils.rotationDirection(fromHct.hue, toHct.hue)
      )
    return Hct.from(outputHue, fromHct.chroma, fromHct.tone).toInt()
  }

  // 把 from 的色相向 to 混合（amount 0..1），保持原色的彩度与明度
  @JvmStatic
  fun hctHue(from: Int, to: Int, amount: Double): Int {
    val ucs = cam16Ucs(from, to, amount)
    val ucsCam = Cam16.fromInt(ucs)
    val fromCam = Cam16.fromInt(from)
    val blended = Hct.from(ucsCam.hue, fromCam.chroma, ColorUtils.lstarFromArgb(from))
    return blended.toInt()
  }

  // 在 CAM16-UCS 空间混合两色（amount 0..1），色相/彩度/明度都会变化
  @JvmStatic
  fun cam16Ucs(from: Int, to: Int, amount: Double): Int {
    val fromCam = Cam16.fromInt(from)
    val toCam = Cam16.fromInt(to)
    val jstar = MathUtils.lerp(fromCam.jstar, toCam.jstar, amount)
    val astar = MathUtils.lerp(fromCam.astar, toCam.astar, amount)
    val bstar = MathUtils.lerp(fromCam.bstar, toCam.bstar, amount)
    return Cam16.fromUcs(jstar, astar, bstar).toInt()
  }
}
