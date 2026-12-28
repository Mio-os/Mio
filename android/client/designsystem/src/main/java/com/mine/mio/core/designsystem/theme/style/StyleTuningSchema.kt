package com.mine.mio.core.designsystem.theme.style

import androidx.compose.runtime.Immutable
import com.mine.mio.core.model.StyleTuningValue
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

private const val FloatCompareEpsilon = 1e-5f
private const val MaxDecimalPrecision = 6

/**
 * 声明式 UI 风格微调参数规格（参数白名单与设置页微调 UI 的唯一同源定义）。
 */
@Immutable
sealed interface StyleTuningParam {
    val key: String
    val label: String
    val description: String

    @Immutable
    data class FloatRange(
        override val key: String,
        override val label: String,
        override val description: String = "",
        val min: Float,
        val max: Float,
        val step: Float,
        val defaultValue: Float,
        val unit: String = "",
    ) : StyleTuningParam {
        init {
            require(key.isNotBlank()) { "FloatRange tuning key must not be blank" }
            require(min.isFinite() && max.isFinite() && step.isFinite() && defaultValue.isFinite()) {
                "FloatRange '$key' requires finite min/max/step/defaultValue"
            }
            require(min < max) { "FloatRange '$key' requires min < max (min=$min, max=$max)" }
            require(step > 0f) { "FloatRange '$key' requires step > 0 (step=$step)" }
            require(defaultValue in min..max) {
                "FloatRange '$key' requires defaultValue in min..max (default=$defaultValue, range=$min..$max)"
            }
        }
    }

    @Immutable
    data class BooleanToggle(
        override val key: String,
        override val label: String,
        override val description: String = "",
        val defaultValue: Boolean,
    ) : StyleTuningParam {
        init {
            require(key.isNotBlank()) { "BooleanToggle tuning key must not be blank" }
        }
    }

    @Immutable
    data class EnumChoice(
        override val key: String,
        override val label: String,
        override val description: String = "",
        val options: Map<String, String>,
        val defaultValue: String,
    ) : StyleTuningParam {
        init {
            require(key.isNotBlank()) { "EnumChoice tuning key must not be blank" }
            require(options.isNotEmpty()) { "EnumChoice '$key' requires non-empty options" }
            require(defaultValue in options.keys) {
                "EnumChoice '$key' requires defaultValue '$defaultValue' in options.keys (${options.keys})"
            }
        }
    }
}

/**
 * 单个 StylePack 的声明式微调参数表及其唯一权威清洗器：
 * - 仅保留 schema 显式声明的键，一律丢弃未声明键（含历史 `baseKind` / `grainOpacity`）；
 * - 拦截 `NaN`/`Infinity` 与类型错配并回落默认值；
 * - `FloatRange` 钳位至 `[min, max]` 并按 `step` 规整去浮点尾差；
 * - `EnumChoice` 非法项回落默认值。
 */
@Immutable
data class StyleTuningSchema(
    val params: List<StyleTuningParam> = emptyList(),
) : List<StyleTuningParam> by params {
    init {
        val seen = HashSet<String>(params.size)
        for (param in params) {
            require(seen.add(param.key)) { "Duplicate StyleTuningParam key: '${param.key}'" }
        }
    }

    fun defaults(): Map<String, StyleTuningValue> {
        if (params.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, StyleTuningValue>(params.size)
        for (param in params) {
            out[param.key] = when (param) {
                is StyleTuningParam.FloatRange -> StyleTuningValue.FloatVal(snapFloat(param, param.defaultValue))
                is StyleTuningParam.BooleanToggle -> StyleTuningValue.BoolVal(param.defaultValue)
                is StyleTuningParam.EnumChoice -> StyleTuningValue.TextVal(param.defaultValue)
            }
        }
        return out
    }

    fun sanitize(raw: Map<String, StyleTuningValue>): Map<String, StyleTuningValue> {
        if (params.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, StyleTuningValue>(params.size)
        for (param in params) {
            val rawVal = raw[param.key]
            out[param.key] = when (param) {
                is StyleTuningParam.FloatRange -> {
                    val candidate = (rawVal as? StyleTuningValue.FloatVal)?.value
                    val resolved = if (candidate != null && candidate.isFinite()) {
                        snapFloat(param, candidate)
                    } else {
                        snapFloat(param, param.defaultValue)
                    }
                    StyleTuningValue.FloatVal(resolved)
                }
                is StyleTuningParam.BooleanToggle -> {
                    val candidate = (rawVal as? StyleTuningValue.BoolVal)?.value ?: param.defaultValue
                    StyleTuningValue.BoolVal(candidate)
                }
                is StyleTuningParam.EnumChoice -> {
                    val candidate = (rawVal as? StyleTuningValue.TextVal)?.value
                    val resolved = if (candidate != null && candidate in param.options.keys) {
                        candidate
                    } else {
                        param.defaultValue
                    }
                    StyleTuningValue.TextVal(resolved)
                }
            }
        }
        return out
    }

    fun isCustomized(raw: Map<String, StyleTuningValue>): Boolean =
        isCustomizedSanitized(sanitize(raw))

    internal fun isCustomizedSanitized(sanitized: Map<String, StyleTuningValue>): Boolean {
        if (params.isEmpty()) return false
        val defaultMap = defaults()
        for (param in params) {
            when (param) {
                is StyleTuningParam.FloatRange -> {
                    val actual = (sanitized[param.key] as StyleTuningValue.FloatVal).value
                    val expected = (defaultMap[param.key] as StyleTuningValue.FloatVal).value
                    if (abs(actual - expected) > FloatCompareEpsilon) return true
                }
                is StyleTuningParam.BooleanToggle, is StyleTuningParam.EnumChoice -> {
                    if (sanitized[param.key] != defaultMap[param.key]) return true
                }
            }
        }
        return false
    }

    companion object {
        val Empty: StyleTuningSchema = StyleTuningSchema(emptyList())
    }
}

internal fun snapFloat(param: StyleTuningParam.FloatRange, raw: Float): Float {
    val clamped = raw.coerceIn(param.min, param.max)
    val minDec = BigDecimal(param.min.toString())
    val maxDec = BigDecimal(param.max.toString())
    val stepDec = BigDecimal(param.step.toString())
    val clampedDec = BigDecimal(clamped.toString())
    val steps = clampedDec
        .subtract(minDec)
        .divide(stepDec, MaxDecimalPrecision + 4, RoundingMode.HALF_UP)
        .setScale(0, RoundingMode.HALF_UP)
    val steppedDec = minDec.add(stepDec.multiply(steps))
    val boundedDec = when {
        steppedDec < minDec -> minDec
        steppedDec > maxDec -> maxDec
        else -> steppedDec
    }
    val precision = maxOf(
        decimalPlaces(param.step),
        decimalPlaces(param.min),
        decimalPlaces(param.max),
    ).coerceAtMost(MaxDecimalPrecision)
    val rounded = boundedDec
        .setScale(precision, RoundingMode.HALF_UP)
        .toFloat()
        .coerceIn(param.min, param.max)
    return if (rounded == 0f) 0f else rounded
}

private fun decimalPlaces(value: Float): Int {
    if (!value.isFinite()) return 0
    val normalized = BigDecimal(value.toString()).stripTrailingZeros()
    return normalized.scale().coerceAtLeast(0)
}

fun Map<String, StyleTuningValue>.floatTuning(key: String, fallback: Float): Float =
    (this[key] as? StyleTuningValue.FloatVal)?.value?.takeIf { it.isFinite() } ?: fallback

fun Map<String, StyleTuningValue>.boolTuning(key: String, fallback: Boolean): Boolean =
    (this[key] as? StyleTuningValue.BoolVal)?.value ?: fallback

fun Map<String, StyleTuningValue>.enumTuning(key: String, fallback: String): String =
    (this[key] as? StyleTuningValue.TextVal)?.value ?: fallback
