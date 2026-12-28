package com.mine.mio.core.designsystem.component

import com.mine.mio.core.model.COMPRESS_KEEP_PERCENT_MAX
import com.mine.mio.core.model.COMPRESS_KEEP_PERCENT_MIN
import com.mine.mio.core.model.COMPRESS_KEEP_PERCENT_STEP
import com.mine.mio.core.model.COMPRESS_PRECOMPACT_PERCENT_MAX
import com.mine.mio.core.model.COMPRESS_PRECOMPACT_PERCENT_MIN
import com.mine.mio.core.model.COMPRESS_PRECOMPACT_PERCENT_OFF
import com.mine.mio.core.model.COMPRESS_PRECOMPACT_PERCENT_STEP
import com.mine.mio.core.model.COMPRESS_RATIO_MAX
import com.mine.mio.core.model.COMPRESS_RATIO_MIN
import com.mine.mio.core.model.COMPRESS_RATIO_STEP
import com.mine.mio.core.model.COMPRESS_TRIGGER_PERCENT_MAX
import com.mine.mio.core.model.COMPRESS_TRIGGER_PERCENT_MIN
import com.mine.mio.core.model.COMPRESS_TRIGGER_PERCENT_OFF
import com.mine.mio.core.model.COMPRESS_TRIGGER_PERCENT_STEP

// 上下文压缩四把滚轮（预压缩比例 / 触顶压缩比例 / 保留比例 / 压缩比）的档位表与换算（纯函数，零 Compose 依赖）。
// 全局 / 助手 / 会话三处共用；数字一律取 core:model 常量。
object CompressWheels {

    // 预压缩比例档位值表（首项 = 关闭 0，其后 30..90 step 5）
    private val precompactValues = listOf(COMPRESS_PRECOMPACT_PERCENT_OFF) +
        (COMPRESS_PRECOMPACT_PERCENT_MIN..COMPRESS_PRECOMPACT_PERCENT_MAX step COMPRESS_PRECOMPACT_PERCENT_STEP).toList()

    // 触顶压缩比例档位值表（首项 = 关闭 0，其后 50..95 step 5）
    private val triggerValues = listOf(COMPRESS_TRIGGER_PERCENT_OFF) +
        (COMPRESS_TRIGGER_PERCENT_MIN..COMPRESS_TRIGGER_PERCENT_MAX step COMPRESS_TRIGGER_PERCENT_STEP).toList()

    // 保留比例档位值表
    private val keepValues =
        (COMPRESS_KEEP_PERCENT_MIN..COMPRESS_KEEP_PERCENT_MAX step COMPRESS_KEEP_PERCENT_STEP).toList()

    // 压缩比档位值表
    private val ratioValues =
        (COMPRESS_RATIO_MIN..COMPRESS_RATIO_MAX step COMPRESS_RATIO_STEP).toList()

    // 统一展示文案：0 显示「关闭」，其余显示「X%」
    fun percentOrOff(value: Int, offLabel: String): String =
        if (value <= 0) offLabel else "$value%"

    // 预压缩比例滚轮条目表（「关闭」、「30%」…「90%」）
    fun precompactEntries(offLabel: String): List<String> =
        precompactValues.map { percentOrOff(it, offLabel) }

    fun precompactIndex(value: Int): Int {
        if (value <= 0) return 0
        val clamped = value.coerceIn(COMPRESS_PRECOMPACT_PERCENT_MIN, COMPRESS_PRECOMPACT_PERCENT_MAX)
        return precompactValues.indexOfFirst { it >= clamped }.coerceAtLeast(1)
    }

    fun precompactValue(index: Int): Int =
        precompactValues.getOrNull(index) ?: COMPRESS_PRECOMPACT_PERCENT_OFF

    // 触顶压缩比例滚轮条目表（「关闭」、「50%」…「95%」）
    fun triggerEntries(offLabel: String): List<String> =
        triggerValues.map { percentOrOff(it, offLabel) }

    fun triggerIndex(value: Int): Int {
        if (value <= 0) return 0
        val clamped = value.coerceIn(COMPRESS_TRIGGER_PERCENT_MIN, COMPRESS_TRIGGER_PERCENT_MAX)
        return triggerValues.indexOfFirst { it >= clamped }.coerceAtLeast(1)
    }

    fun triggerValue(index: Int): Int =
        triggerValues.getOrNull(index) ?: COMPRESS_TRIGGER_PERCENT_OFF

    // 保留比例滚轮条目表（「5%」…「90%」）
    fun keepEntries(): List<String> = keepValues.map { "$it%" }

    fun keepIndex(value: Int): Int =
        (value.coerceIn(COMPRESS_KEEP_PERCENT_MIN, COMPRESS_KEEP_PERCENT_MAX) - COMPRESS_KEEP_PERCENT_MIN) /
            COMPRESS_KEEP_PERCENT_STEP

    fun keepValue(index: Int): Int =
        keepValues.getOrNull(index) ?: COMPRESS_KEEP_PERCENT_MIN

    // 压缩比滚轮条目表（「2」…「100」；比值不带 % 号）
    fun ratioEntries(): List<String> = ratioValues.map { "$it" }

    fun ratioIndex(value: Int): Int =
        (value.coerceIn(COMPRESS_RATIO_MIN, COMPRESS_RATIO_MAX) - COMPRESS_RATIO_MIN) / COMPRESS_RATIO_STEP

    fun ratioValue(index: Int): Int =
        ratioValues.getOrNull(index) ?: COMPRESS_RATIO_MIN
}
