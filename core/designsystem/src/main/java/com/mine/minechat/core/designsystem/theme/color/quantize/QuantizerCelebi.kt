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

// Celebi 图像量化器：先用 Wu 量化结果做 K-Means 初始质心，再用 Wsmeans 收敛
object QuantizerCelebi {
  // 把像素量化为最多 maxColors 种颜色，返回 颜色→像素数 映射
  fun quantize(pixels: IntArray, maxColors: Int): Map<Int, Int> {
    val wu = QuantizerWu()
    val wuResult = wu.quantize(pixels, maxColors)
    val wuClustersAsObjects = wuResult.colorToCount.keys
    var index = 0
    val wuClusters = IntArray(wuClustersAsObjects.size)
    for (argb in wuClustersAsObjects) {
      wuClusters[index++] = argb
    }
    return QuantizerWsmeans.quantize(pixels, wuClusters, maxColors)
  }
}
