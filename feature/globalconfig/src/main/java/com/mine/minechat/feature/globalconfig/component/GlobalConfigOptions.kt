package com.mine.minechat.feature.globalconfig.component

import java.util.Locale
import kotlin.math.roundToInt

// 采样滚轮（温度 / Top-p）的取值域与显示口径：0.05 一档、首档「关闭」，纯函数可供 JVM 单测。
// 压缩滚轮的档位表住公共件 CompressWheels，不在本文件。

// 采样步进档：`tick * 5 / 100f` = 每档 0.05。
private const val ParamStepTicksThreshold = 5

// 温度滚轮档数：0.05 × 40 = 2.00 上限。
internal const val TemperatureTickCount = 40

// Top-p 滚轮档数：0.05 × 20 = 1.00 上限。
internal const val TopPTickCount = 20

// 采样滚轮条目表：第 0 档固定是「关闭」，其后是 0.05 步进的档位文字。
internal fun paramEntries(offLabel: String, tickCount: Int): List<String> =
    listOf(offLabel) + (0..tickCount).map { paramLabel(it) }

// 采样值 → 滚轮初始索引（null = 关闭 ⇒ 0）。
internal fun paramIndex(value: Float?, tickCount: Int): Int =
    value?.let { ((it * 20).roundToInt() + 1).coerceIn(0, tickCount + 1) } ?: 0

// 滚轮索引 → 采样值（0 = 关闭 ⇒ null）。
internal fun paramValueAt(index: Int): Float? =
    if (index <= 0) null else (index - 1) * ParamStepTicksThreshold / 100f

// 采样值 → 行尾胶囊文字（null ⇒「关闭」；否则两位小数）。
internal fun paramDisplay(value: Float?, offLabel: String): String =
    value?.let { String.format(Locale.US, "%.2f", it) } ?: offLabel

// 采样档位文字（两位小数）。
private fun paramLabel(tick: Int): String =
    String.format(Locale.US, "%.2f", tick * ParamStepTicksThreshold / 100f)
