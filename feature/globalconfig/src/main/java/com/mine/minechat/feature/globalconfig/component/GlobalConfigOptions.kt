package com.mine.minechat.feature.globalconfig.component

import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MAX
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MIN
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_STEP
import com.mine.minechat.core.model.COMPRESS_TARGET_TOKENS_MAX
import com.mine.minechat.core.model.COMPRESS_TARGET_TOKENS_MIN
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_MAX
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_MIN
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_OFF
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_STEP
import com.mine.minechat.core.model.DEFAULT_COMPRESS_TARGET_TOKENS
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 全局配置页的四把滚轮（温度 / Top-p / 压缩触发比例 / 压缩保留比例 / 摘要目标）的**取值域与显示口径**。
 *
 * 值域一律从 `core:model` 的常量推，不在本页写死数字：同一语义在助手页 / 聊天弹窗 / 本页三处出现，
 * 各写一份必然漂（`AssistantCompressParts` 与聊天 `CompressDialog` 两处已是同一把尺子的先例）。
 * 纯函数、无 Compose 依赖，故可被 JVM 单测直接钉住（见 `GlobalConfigOptionsTest`）。
 */

/** 采样步进档：`tick * 5 / 100f` = 每档 0.05（与助手模型配置页同一把尺子）。 */
private const val ParamStepTicksThreshold = 5

/** 温度滚轮档数：0.05 × 40 = 2.00 上限。 */
internal const val TemperatureTickCount = 40

/** Top-p 滚轮档数：0.05 × 20 = 1.00 上限。 */
internal const val TopPTickCount = 20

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

/** 压缩触发比例档位表：首档 = 关闭（0），其后 `MIN..MAX step STEP`（默认档 = 关闭 ⇒ 开箱不自动压缩）。 */
private val TriggerOptions: List<Int> =
    listOf(COMPRESS_TRIGGER_PERCENT_OFF) +
        (COMPRESS_TRIGGER_PERCENT_MIN..COMPRESS_TRIGGER_PERCENT_MAX step COMPRESS_TRIGGER_PERCENT_STEP).toList()

internal fun triggerEntries(offLabel: String): List<String> =
    listOf(offLabel) + TriggerOptions.drop(1).map { "$it%" }

/** 触发比例 → 滚轮索引；不在表里的值一并落「关闭」，不就近取档（就近 = 用户没选过的档位被当成他选的）。 */
internal fun triggerIndex(percent: Int): Int = TriggerOptions.indexOf(percent).takeIf { it >= 0 } ?: 0

internal fun triggerValueAt(index: Int): Int = TriggerOptions.getOrNull(index) ?: COMPRESS_TRIGGER_PERCENT_OFF

internal fun triggerDisplay(percent: Int, offLabel: String): String =
    if (percent <= COMPRESS_TRIGGER_PERCENT_OFF) offLabel else "$percent%"

/** 压缩保留比例档位表（纯百分比，无「关闭」档——保留段永远存在）。 */
internal fun keepEntries(): List<String> =
    (COMPRESS_KEEP_PERCENT_MIN..COMPRESS_KEEP_PERCENT_MAX step COMPRESS_KEEP_PERCENT_STEP).map { "$it%" }

/** 保留比例 → 滚轮索引（库里的脏值夹进范围，不抛）。 */
internal fun keepIndex(percent: Int): Int =
    (percent.coerceIn(COMPRESS_KEEP_PERCENT_MIN, COMPRESS_KEEP_PERCENT_MAX) - COMPRESS_KEEP_PERCENT_MIN) /
        COMPRESS_KEEP_PERCENT_STEP

internal fun keepValueAt(index: Int): Int = COMPRESS_KEEP_PERCENT_MIN + index * COMPRESS_KEEP_PERCENT_STEP

/** 摘要目标 token 的滚轮步进（200 一档 ⇒ 200..8000 共 40 档：够细、又是一屏滚得动的量级）。 */
private const val TargetStep = 200

private val TargetOptions: List<Int> =
    (COMPRESS_TARGET_TOKENS_MIN..COMPRESS_TARGET_TOKENS_MAX step TargetStep).toList()

internal fun targetEntries(): List<String> = TargetOptions.map { it.toString() }

internal fun targetIndex(tokens: Int): Int =
    ((tokens.coerceIn(COMPRESS_TARGET_TOKENS_MIN, COMPRESS_TARGET_TOKENS_MAX) - COMPRESS_TARGET_TOKENS_MIN) / TargetStep)
        .coerceIn(0, TargetOptions.lastIndex)

internal fun targetValueAt(index: Int): Int = TargetOptions.getOrNull(index) ?: DEFAULT_COMPRESS_TARGET_TOKENS
