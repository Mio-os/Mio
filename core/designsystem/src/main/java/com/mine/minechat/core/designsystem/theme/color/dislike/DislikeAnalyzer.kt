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
package com.mine.minechat.core.designsystem.theme.color.dislike

import com.mine.minechat.core.designsystem.theme.color.hct.Hct
import kotlin.math.round

// 普遍讨厌色（暗黄绿）的检测与修正
object DislikeAnalyzer {
  // 是否为讨厌色：非中性的暗黄绿
  @JvmStatic
  fun isDisliked(hct: Hct): Boolean {
    val huePasses = round(hct.hue) >= 90.0 && round(hct.hue) <= 111.0
    val chromaPasses = round(hct.chroma) > 16.0
    val tonePasses = round(hct.tone) < 65.0
    return huePasses && chromaPasses && tonePasses
  }

  // 若是讨厌色则提亮到可接受
  @JvmStatic
  fun fixIfDisliked(hct: Hct): Hct =
    if (isDisliked(hct)) {
      Hct.from(hct.hue, hct.chroma, 70.0)
    } else {
      hct
    }
}
