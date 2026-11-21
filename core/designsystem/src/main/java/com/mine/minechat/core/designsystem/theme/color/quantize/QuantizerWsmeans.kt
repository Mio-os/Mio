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

import java.util.Arrays
import java.util.LinkedHashMap
import java.util.Random
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

// 加权平方均值（Wsmeans）图像量化器：优化版 K-Means，用去重与三角不等式减少比较次数
object QuantizerWsmeans {
  private class Distance() : Comparable<Distance> {
    var index = -1
    var distance = -1.0

    override fun compareTo(other: Distance): Int {
      return distance.compareTo(other.distance)
    }
  }

  private const val MAX_ITERATIONS = 10
  private const val MIN_MOVEMENT_DISTANCE = 3.0

  // 把输入像素量化为最多 maxColors 种颜色，返回 颜色→像素数 映射
  fun quantize(inputPixels: IntArray, startingClusters: IntArray, maxColors: Int): Map<Int, Int> {
    // 固定种子保证结果可复现
    val random = Random(0x42688L)
    val pixelToCount: MutableMap<Int, Int> = LinkedHashMap()
    val points = arrayOfNulls<DoubleArray>(inputPixels.size)
    val pixels = IntArray(inputPixels.size)
    val pointProvider: PointProvider = PointProviderLab()
    var pointCount = 0
    for (i in inputPixels.indices) {
      val inputPixel = inputPixels[i]
      val pixelCount = pixelToCount[inputPixel]
      if (pixelCount == null) {
        points[pointCount] = pointProvider.fromInt(inputPixel)
        pixels[pointCount] = inputPixel
        pointCount++
        pixelToCount[inputPixel] = 1
      } else {
        pixelToCount[inputPixel] = pixelCount + 1
      }
    }
    val counts = IntArray(pointCount)
    for (i in 0 until pointCount) {
      val pixel = pixels[i]
      val count = pixelToCount[pixel]!!
      counts[i] = count
    }
    var clusterCount = min(maxColors, pointCount)
    if (startingClusters.isNotEmpty()) {
      clusterCount = min(clusterCount, startingClusters.size)
    }
    val clusters = arrayOfNulls<DoubleArray>(clusterCount)
    var clustersCreated = 0
    for (i in startingClusters.indices) {
      clusters[i] = pointProvider.fromInt(startingClusters[i])
      clustersCreated++
    }
    val additionalClustersNeeded = clusterCount - clustersCreated
    if (additionalClustersNeeded > 0) {
      for (i in 0 until additionalClustersNeeded) {}
    }
    val clusterIndices = IntArray(pointCount) { random.nextInt(clusterCount) }
    val indexMatrix = Array(clusterCount) { IntArray(clusterCount) }
    val distanceToIndexMatrix = Array(clusterCount) { Array(clusterCount) { Distance() } }
    val pixelCountSums = IntArray(clusterCount)
    for (iteration in 0 until MAX_ITERATIONS) {
      for (i in 0 until clusterCount) {
        for (j in i + 1 until clusterCount) {
          val distance = pointProvider.distance(clusters[i]!!, clusters[j]!!)
          distanceToIndexMatrix[j][i].distance = distance
          distanceToIndexMatrix[j][i].index = i
          distanceToIndexMatrix[i][j].distance = distance
          distanceToIndexMatrix[i][j].index = j
        }
        Arrays.sort(distanceToIndexMatrix[i])
        for (j in 0 until clusterCount) {
          indexMatrix[i][j] = distanceToIndexMatrix[i][j].index
        }
      }
      var pointsMoved = 0
      for (i in 0 until pointCount) {
        val point = points[i]!!
        val previousClusterIndex = clusterIndices[i]
        val previousCluster = clusters[previousClusterIndex]!!
        val previousDistance = pointProvider.distance(point, previousCluster)
        var minimumDistance = previousDistance
        var newClusterIndex = -1
        for (j in 0 until clusterCount) {
          if (distanceToIndexMatrix[previousClusterIndex][j].distance >= 4 * previousDistance) {
            continue
          }
          val distance = pointProvider.distance(point, clusters[j]!!)
          if (distance < minimumDistance) {
            minimumDistance = distance
            newClusterIndex = j
          }
        }
        if (newClusterIndex != -1) {
          val distanceChange = abs(sqrt(minimumDistance) - sqrt(previousDistance))
          if (distanceChange > MIN_MOVEMENT_DISTANCE) {
            pointsMoved++
            clusterIndices[i] = newClusterIndex
          }
        }
      }
      if (pointsMoved == 0 && iteration != 0) {
        break
      }
      val componentASums = DoubleArray(clusterCount)
      val componentBSums = DoubleArray(clusterCount)
      val componentCSums = DoubleArray(clusterCount)
      pixelCountSums.fill(0)
      for (i in 0 until pointCount) {
        val clusterIndex = clusterIndices[i]
        val point = points[i]!!
        val count = counts[i]
        pixelCountSums[clusterIndex] += count
        componentASums[clusterIndex] += point[0] * count
        componentBSums[clusterIndex] += point[1] * count
        componentCSums[clusterIndex] += point[2] * count
      }
      for (i in 0 until clusterCount) {
        val count = pixelCountSums[i]
        if (count == 0) {
          clusters[i] = doubleArrayOf(0.0, 0.0, 0.0)
          continue
        }
        val a = componentASums[i] / count
        val b = componentBSums[i] / count
        val c = componentCSums[i] / count
        clusters[i] = doubleArrayOf(a, b, c)
      }
    }
    val argbToPopulation: MutableMap<Int, Int> = LinkedHashMap()
    for (i in 0 until clusterCount) {
      val count = pixelCountSums[i]
      if (count == 0) {
        continue
      }
      val possibleNewCluster = pointProvider.toInt(clusters[i]!!)
      if (argbToPopulation.containsKey(possibleNewCluster)) {
        continue
      }
      argbToPopulation[possibleNewCluster] = count
    }
    return argbToPopulation
  }
}
