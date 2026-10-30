package com.mine.minechat.core.designsystem.component

import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MAX
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MIN
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_STEP
import com.mine.minechat.core.model.COMPRESS_RATIO_MAX
import com.mine.minechat.core.model.COMPRESS_RATIO_MIN
import com.mine.minechat.core.model.COMPRESS_RATIO_STEP
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_MAX
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_MIN
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_OFF
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_STEP

/**
 * 上下文压缩三把滚轮（触发比例 / 保留比例 / 压缩比）的档位表与换算（纯函数，零 Compose 依赖）。
 *
 * 助手「上下文压缩」分区、全局配置「上下文压缩」分区、聊天配置弹窗三处消费，各写一份必然漂。
 * 数字一律取 `core:model` 常量（跨面口径铁律：各面不得自写数字）。
 *
 * 表内无「关闭」档：「关自动」的语义由压缩方式枚举（手动）承担。
 * [triggerIndex] 对 `OFF` / 脏值不就近取档、落首档，仅防越界。
 */
object CompressWheels {

    /** 触发比例档位值表：`MIN..MAX` step `STEP`（如 50..95 步 5）。 */
    private val triggerValues =
        (COMPRESS_TRIGGER_PERCENT_MIN..COMPRESS_TRIGGER_PERCENT_MAX step COMPRESS_TRIGGER_PERCENT_STEP).toList()

    /** 保留比例档位值表：`MIN..MAX` step `STEP`（如 5..90 步 5）。 */
    private val keepValues =
        (COMPRESS_KEEP_PERCENT_MIN..COMPRESS_KEEP_PERCENT_MAX step COMPRESS_KEEP_PERCENT_STEP).toList()

    /** 压缩比档位值表：`MIN..MAX` step `STEP`（如 2..100 步 1）。 */
    private val ratioValues =
        (COMPRESS_RATIO_MIN..COMPRESS_RATIO_MAX step COMPRESS_RATIO_STEP).toList()

    /** 触发比例滚轮条目表（「50%」…「95%」）。 */
    fun triggerEntries(): List<String> = triggerValues.map { "$it%" }

    /** 触发比例 → 滚轮初始索引（`OFF`/越界 → 首档）。 */
    fun triggerIndex(value: Int): Int =
        if (value <= COMPRESS_TRIGGER_PERCENT_OFF) 0
        else triggerValues.indexOf(value.coerceIn(COMPRESS_TRIGGER_PERCENT_MIN, COMPRESS_TRIGGER_PERCENT_MAX))

    /** 滚轮索引 → 触发比例（越界夹回首档）。 */
    fun triggerValue(index: Int): Int =
        triggerValues.getOrNull(index) ?: COMPRESS_TRIGGER_PERCENT_MIN

    /** 保留比例滚轮条目表（「5%」…「90%」）。 */
    fun keepEntries(): List<String> = keepValues.map { "$it%" }

    /** 保留比例 → 滚轮初始索引（越界夹进范围，不抛——该值来自库，脏数据不该让页面崩）。 */
    fun keepIndex(value: Int): Int =
        (value.coerceIn(COMPRESS_KEEP_PERCENT_MIN, COMPRESS_KEEP_PERCENT_MAX) - COMPRESS_KEEP_PERCENT_MIN) /
            COMPRESS_KEEP_PERCENT_STEP

    /** 滚轮索引 → 保留比例（越界夹回首档）。 */
    fun keepValue(index: Int): Int =
        keepValues.getOrNull(index) ?: COMPRESS_KEEP_PERCENT_MIN

    /** 压缩比滚轮条目表（「2」…「100」；比值不是百分比，不带 % 号）。 */
    fun ratioEntries(): List<String> = ratioValues.map { "$it" }

    /** 压缩比 → 滚轮初始索引（越界夹进范围）。 */
    fun ratioIndex(value: Int): Int =
        (value.coerceIn(COMPRESS_RATIO_MIN, COMPRESS_RATIO_MAX) - COMPRESS_RATIO_MIN) / COMPRESS_RATIO_STEP

    /** 滚轮索引 → 压缩比（越界夹回首档）。 */
    fun ratioValue(index: Int): Int =
        ratioValues.getOrNull(index) ?: COMPRESS_RATIO_MIN
}
