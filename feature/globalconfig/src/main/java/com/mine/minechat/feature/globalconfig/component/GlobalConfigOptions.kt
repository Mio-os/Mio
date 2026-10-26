package com.mine.minechat.feature.globalconfig.component

import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MAX
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MIN
import com.mine.minechat.core.model.COMPRESS_TARGET_TOKENS_MAX
import com.mine.minechat.core.model.COMPRESS_TARGET_TOKENS_MIN
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 全局配置页的两把采样滚轮（温度 / Top-p）的**取值域与显示口径**。
 *
 * 值域一律从 `core:model` 的常量推、档位步进与助手模型配置页同一把尺子（0.05 一档、首档「关闭」），
 * 不在本页写死数字。纯函数、无 Compose 依赖，故可被 JVM 单测直接钉住。
 *
 * 压缩的取值域不在这里：那颗弹窗（公共件 `CompressParamsDialog`）自己收 `IntRange`，
 * 由调用处直接传 `COMPRESS_TARGET_TOKENS_MIN..MAX` / `COMPRESS_KEEP_PERCENT_MIN..MAX`。
 */

/** 采样步进档：`tick * 5 / 100f` = 每档 0.05。 */
private const val ParamStepTicksThreshold = 5

/** 温度滚轮档数：0.05 × 40 = 2.00 上限。 */
internal const val TemperatureTickCount = 40

/** Top-p 滚轮档数：0.05 × 20 = 1.00 上限。 */
internal const val TopPTickCount = 20

/** 压缩摘要目标 / 保留比例的取值域（与弹窗同一份常量来源）。 */
internal val CompressTargetRange = COMPRESS_TARGET_TOKENS_MIN..COMPRESS_TARGET_TOKENS_MAX
internal val CompressKeepRange = COMPRESS_KEEP_PERCENT_MIN..COMPRESS_KEEP_PERCENT_MAX

/** 采样滚轮条目表：第 0 档固定是 [offLabel]（= 关闭，该键不进请求体），其后是 0.05 步进的档位文字。 */
internal fun paramEntries(offLabel: String, tickCount: Int): List<String> =
    listOf(offLabel) + (0..tickCount).map { paramLabel(it) }

/** 采样值 → 滚轮初始索引（null = 关闭 ⇒ 0；否则第 (tick + 1) 档）。 */
internal fun paramIndex(value: Float?, tickCount: Int): Int =
    value?.let { ((it * 20).roundToInt() + 1).coerceIn(0, tickCount + 1) } ?: 0

/** 滚轮索引 → 采样值（0 = 关闭 ⇒ null）。 */
internal fun paramValueAt(index: Int): Float? =
    if (index <= 0) null else (index - 1) * ParamStepTicksThreshold / 100f

/** 采样值 → 行尾胶囊文字（null ⇒ 「关闭」；否则两位小数，Locale.US 固定小数点）。 */
internal fun paramDisplay(value: Float?, offLabel: String): String =
    value?.let { String.format(Locale.US, "%.2f", it) } ?: offLabel

/** 采样档位文字（两位小数，如 0.05 / 1.25）。 */
private fun paramLabel(tick: Int): String =
    String.format(Locale.US, "%.2f", tick * ParamStepTicksThreshold / 100f)
