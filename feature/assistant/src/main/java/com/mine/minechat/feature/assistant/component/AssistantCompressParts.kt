package com.mine.minechat.feature.assistant.component

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.component.ValuePill
import com.mine.minechat.core.designsystem.component.WheelSheet
import com.mine.minechat.core.domain.task.CompressionPlanner
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MAX
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_MIN
import com.mine.minechat.core.model.COMPRESS_KEEP_PERCENT_STEP
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_MAX
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_MIN
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_OFF
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_STEP
import com.mine.minechat.feature.assistant.R

/**
 * 模型配置页的**上下文压缩**三件（2026-09-27 自 [AssistantModelConfigParts.kt] 拆出——
 * 加完压缩三行后该文件 400 行，破了「单 .kt 300 行」硬闸；拆法与该页 2026-09-26 那次拆包同例）。
 *
 * 内容：参数设置分区的压缩两行（[compressItems]，接在 [ParamSettingSection] 尾部）+ 其携带的载体
 * [CompressSetting]、两把整数档位滚轮的宿主 [ChoiceWheelSheet]、以及档位表 / 换算纯函数。
 * 「压缩模型」行在模型设置分区，与聊天模型同构，故留在原文件的 [ModelSettingSection] 里。
 */

/**
 * 上下文压缩四项配置（助手级，`design/功能/自动压缩/方案.md` §1/§3.5）。
 *
 * 两个「不可用」条件是**并列**的：[modelReady] = 压缩模型已配（`TaskModelResolver.compressModelId` 非空）、
 * [windowTokens] = **分母**（聊天模型上下文窗口，`TaskModelResolver.chatWindowTokens`；未手填按默认 262000，
 * 0 = 聊天模型行不存在）。任一不满足都要在副标题说清——否则用户拨了比例却什么都不发生，只会觉得「压缩坏了」。
 */
internal data class CompressSetting(
    val triggerPercent: Int,
    val keepPercent: Int,
    val windowTokens: Int,
    val modelReady: Boolean,
)

/**
 * 参数设置分区里的压缩两行（触发比例 / 保留比例）；写成 [CardGroupScope] 扩展以与其余行共享同一气泡
 * （由 [ParamSettingSection] 在同一 `CardGroup` 块里调用，故本件不出现在任何 Composable 签名上）。
 *
 * ⚠ **本件不是 `@Composable`**：`CardGroup` 的 content lambda 是普通 lambda（`item` 只做登记，不是组合调用），
 * 在里面调 `@Composable` 函数编不过。`stringResource` 仍可用——它落在 `item` 的 `@Composable` 子 lambda 里。
 *
 * 副标题带 **token 换算**（`窗口 × 百分比`）是本页唯一能让用户看出「触发线与保留段其实是同一把尺子」的地方
 * （方案 §3.5）：只显百分比的话，「75%」与「30%」看着像两个不相干的旋钮。
 */
internal fun CardGroupScope.compressItems(
    compress: CompressSetting,
    offLabel: String,
    onTriggerClick: () -> Unit,
    onKeepClick: () -> Unit,
) {
    item(
        onClick = onTriggerClick,
        headlineContent = { Text(stringResource(R.string.assistant_compress_threshold)) },
        supportingContent = {
            Text(
                text = when {
                    !compress.modelReady -> stringResource(R.string.assistant_compress_model_required)
                    compress.windowTokens <= 0 -> stringResource(R.string.assistant_compress_window_required)
                    compress.triggerPercent <= 0 -> stringResource(R.string.assistant_compress_trigger_off)
                    else -> stringResource(
                        R.string.assistant_compress_trigger_desc,
                        compress.triggerPercent,
                        tokenAmountText(CompressionPlanner.rulerTokens(compress.windowTokens, compress.triggerPercent)),
                    )
                },
            )
        },
        trailingContent = { ValuePill(text = triggerPercentDisplay(compress.triggerPercent, offLabel)) },
    )
    item(
        onClick = onKeepClick,
        headlineContent = { Text(stringResource(R.string.assistant_compress_keep)) },
        supportingContent = {
            Text(
                text = if (compress.windowTokens <= 0) stringResource(R.string.assistant_compress_window_required)
                else stringResource(
                    R.string.assistant_compress_keep_desc,
                    compress.keepPercent,
                    tokenAmountText(CompressionPlanner.rulerTokens(compress.windowTokens, compress.keepPercent)),
                ),
            )
        },
        trailingContent = { ValuePill(text = "${compress.keepPercent}%") },
    )
}

/**
 * 整数档位滚轮宿主（触发比例 / 保留比例共用）：条目表与初始索引由调用方给（各档显示文字见本文件底部纯函数），
 * 本件只做 show 守卫 + 转交——与 [ParamWheelSheet] 同样的角色（那边是 `Float?` 采样值专用）。
 */
@Composable
internal fun ChoiceWheelSheet(
    show: Boolean,
    title: String,
    entries: List<String>,
    initialIndex: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    if (show) {
        WheelSheet(
            title = title,
            entries = entries,
            initialIndex = initialIndex,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        )
    }
}

// ---- 上下文压缩的两把滚轮（方案 §1 档位表 / §3.5）----

/**
 * 触发比例档位表：首档 = 「关闭」（[COMPRESS_TRIGGER_PERCENT_OFF]，**默认档** ⇒ 开箱不自动压缩）。
 *
 * 表由 `core:model` 的常量推、不写死数字：两张表（本页 / 聊天弹窗）分居两个 feature，
 * 各写一份必然漂（同一条助手级参数在两个面上可选范围不同 = 静默不一致，见 `COMPRESS_KEEP_PERCENT_MIN` 的 ⚠）。
 */
private val CompressTriggerOptions: List<Int> =
    listOf(COMPRESS_TRIGGER_PERCENT_OFF) +
        (COMPRESS_TRIGGER_PERCENT_MIN..COMPRESS_TRIGGER_PERCENT_MAX step COMPRESS_TRIGGER_PERCENT_STEP).toList()

/** 保留比例的档位范围（口径在 `core:model`，助手页滚轮与聊天弹窗共用）。 */
private val CompressKeepPercentRange = COMPRESS_KEEP_PERCENT_MIN..COMPRESS_KEEP_PERCENT_MAX

/** 触发比例的值胶囊文字：`0` → 「关闭」，其余 → 「75%」。 */
internal fun triggerPercentDisplay(value: Int, offLabel: String): String =
    if (value <= 0) offLabel else "$value%"

/** 滚轮条目表：触发比例（第 0 档 = 「关闭」）。 */
internal fun triggerPercentEntries(offLabel: String): List<String> =
    listOf(offLabel) + CompressTriggerOptions.drop(1).map { "$it%" }

/**
 * 触发比例 → 滚轮初始索引（0 = 关闭）。
 * 不在表里的值（老库遗留的绝对 token 阈值 / 手改值）一并落「关闭」，**不静默就近取档**——
 * 就近取档 = 用户没选过的档位被当成他选的（老库那两列的值一律换算不出来，方案 §5.2）。
 */
internal fun triggerPercentIndex(value: Int): Int =
    CompressTriggerOptions.indexOf(value).takeIf { it >= 0 } ?: 0

/** 滚轮索引 → 触发比例（越界夹回「关闭」）。 */
internal fun triggerPercentValue(index: Int): Int =
    CompressTriggerOptions.getOrNull(index) ?: COMPRESS_TRIGGER_PERCENT_OFF

/** 滚轮条目表：保留比例（`MIN..MAX` step `STEP`，纯百分比）。 */
internal fun keepPercentEntries(): List<String> =
    CompressKeepPercentRange.step(COMPRESS_KEEP_PERCENT_STEP).map { "$it%" }

/** 保留比例 → 滚轮初始索引（越界夹进范围，不抛——该值来自库，脏数据不该让页面崩）。 */
internal fun keepPercentIndex(value: Int): Int =
    (value.coerceIn(COMPRESS_KEEP_PERCENT_MIN, COMPRESS_KEEP_PERCENT_MAX) - COMPRESS_KEEP_PERCENT_MIN) /
        COMPRESS_KEEP_PERCENT_STEP

/** 滚轮索引 → 保留比例。 */
internal fun keepPercentValue(index: Int): Int =
    COMPRESS_KEEP_PERCENT_MIN + index * COMPRESS_KEEP_PERCENT_STEP

/**
 * token 数 → 人读文字（`96000` → 「96k」/ `38400` → 「38.4k」/ `900` → 「900」）：
 * 滚轮副标题拿它显示「这个百分比到底有多大」（方案 §3.5）。
 *
 * 整数算术而非 `String.format`：不引 Locale，也不会冒出「38,4k」这类随系统语言漂移的小数点写法。
 */
internal fun tokenAmountText(tokens: Int): String {
    if (tokens < 1000) return tokens.toString()
    val tenths = tokens / 100
    val frac = tenths % 10
    return if (frac == 0) "${tenths / 10}k" else "${tenths / 10}.${frac}k"
}