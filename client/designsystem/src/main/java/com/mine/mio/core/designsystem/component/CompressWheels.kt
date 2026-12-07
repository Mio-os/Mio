package com.mine.mio.core.designsystem.component

import com.mine.mio.core.model.COMPRESS_KEEP_PERCENT_MAX
import com.mine.mio.core.model.COMPRESS_KEEP_PERCENT_MIN
import com.mine.mio.core.model.COMPRESS_KEEP_PERCENT_STEP
import com.mine.mio.core.model.COMPRESS_RATIO_MAX
import com.mine.mio.core.model.COMPRESS_RATIO_MIN
import com.mine.mio.core.model.COMPRESS_RATIO_STEP
import com.mine.mio.core.model.COMPRESS_TRIGGER_PERCENT_MAX
import com.mine.mio.core.model.COMPRESS_TRIGGER_PERCENT_MIN
import com.mine.mio.core.model.COMPRESS_TRIGGER_PERCENT_STEP
import com.mine.mio.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT

// 上下文压缩四把滚轮（压缩方式 / 触发比例 / 保留比例 / 压缩比）的档位表与换算（纯函数，零 Compose 依赖）。
// 全局 / 助手 / 会话三处共用；数字一律取 core:model 常量。
object CompressWheels {

    // 触发比例档位值表
    private val triggerValues =
        (COMPRESS_TRIGGER_PERCENT_MIN..COMPRESS_TRIGGER_PERCENT_MAX step COMPRESS_TRIGGER_PERCENT_STEP).toList()

    // 保留比例档位值表
    private val keepValues =
        (COMPRESS_KEEP_PERCENT_MIN..COMPRESS_KEEP_PERCENT_MAX step COMPRESS_KEEP_PERCENT_STEP).toList()

    // 压缩比档位值表
    private val ratioValues =
        (COMPRESS_RATIO_MIN..COMPRESS_RATIO_MAX step COMPRESS_RATIO_STEP).toList()

    // 压缩方式二选一滚轮条目（0 = 触顶压缩，1 = 预压缩）
    fun modeEntries(thresholdLabel: String, precompactLabel: String): List<String> =
        listOf(thresholdLabel, precompactLabel)

    fun modeIndex(precompact: Boolean): Int = if (precompact) 1 else 0

    fun modeIsPrecompact(index: Int): Boolean = index == 1

    // 触发比例滚轮条目表（「50%」…「95%」）
    fun triggerEntries(): List<String> = triggerValues.map { "$it%" }

    // 触发比例 → 滚轮初始索引（越界夹进范围）。
    // 0 = 旧库迁移行的「未设置/关」：滚轮回落默认档 75（不是最小档 50），确认后落默认值；
    // 取消则保持 0 不动（引擎仍按「关」处理）。显示与引擎语义都不被这一眼篡改。
    fun triggerIndex(value: Int): Int {
        val effective = if (value <= 0) DEFAULT_COMPRESS_TRIGGER_PERCENT else value
        val clamped = effective.coerceIn(COMPRESS_TRIGGER_PERCENT_MIN, COMPRESS_TRIGGER_PERCENT_MAX)
        return triggerValues.indexOfFirst { it >= clamped }.coerceAtLeast(0)
    }

    // 滚轮索引 → 触发比例（越界夹回首档）
    fun triggerValue(index: Int): Int =
        triggerValues.getOrNull(index) ?: COMPRESS_TRIGGER_PERCENT_MIN

    // 保留比例滚轮条目表（「5%」…「90%」）
    fun keepEntries(): List<String> = keepValues.map { "$it%" }

    // 保留比例 → 滚轮初始索引（越界夹进范围，不抛——脏数据不该让页面崩）
    fun keepIndex(value: Int): Int =
        (value.coerceIn(COMPRESS_KEEP_PERCENT_MIN, COMPRESS_KEEP_PERCENT_MAX) - COMPRESS_KEEP_PERCENT_MIN) /
            COMPRESS_KEEP_PERCENT_STEP

    // 滚轮索引 → 保留比例（越界夹回首档）
    fun keepValue(index: Int): Int =
        keepValues.getOrNull(index) ?: COMPRESS_KEEP_PERCENT_MIN

    // 压缩比滚轮条目表（「2」…「100」；比值不带 % 号）
    fun ratioEntries(): List<String> = ratioValues.map { "$it" }

    // 压缩比 → 滚轮初始索引（越界夹进范围）
    fun ratioIndex(value: Int): Int =
        (value.coerceIn(COMPRESS_RATIO_MIN, COMPRESS_RATIO_MAX) - COMPRESS_RATIO_MIN) / COMPRESS_RATIO_STEP

    // 滚轮索引 → 压缩比（越界夹回首档）
    fun ratioValue(index: Int): Int =
        ratioValues.getOrNull(index) ?: COMPRESS_RATIO_MIN
}
