package com.mine.mio.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * 实况拓扑流色 5 槽纯色契约（与 Desktop 100% 同构）：
 * 仅承载纯色槽位，严禁混入 CSS 阴影串。
 */
@Immutable
data class BaseFlowColors(
    val active: Color,
    val wait: Color,
    val thinking: Color,
    val subagent: Color,
    val pinGlow: Color,
)

/** 内置文字墨水包 ID 常量（与 Desktop `inkEngine.ts` 100% 对齐）。 */
object InkPackId {
    const val STANDARD: String = "standard"
    const val SUNSET_SILK: String = "sunset_silk"
    const val AURORA_MIST: String = "aurora_mist"
    const val JADE_INK: String = "jade_ink"

    val ALL: List<String> = listOf(STANDARD, SUNSET_SILK, AURORA_MIST, JADE_INK)
}

enum class InkSlot {
    Heading,
    Metric,
    Assistant,
    Thinking,
}

enum class InkTone {
    Primary,
    Muted,
}

@Immutable
sealed interface InkPackSlotSpec {
    val tone: InkTone

    @Immutable
    data class Solid(
        override val tone: InkTone,
    ) : InkPackSlotSpec

    @Immutable
    data class Gradient(
        val stops: List<Color>,
        val stopPositions: List<Float>,
        val angleDeg: Float,
        override val tone: InkTone,
    ) : InkPackSlotSpec
}

@Immutable
sealed interface InkFill {
    @Immutable
    data class Solid(
        val color: Color,
    ) : InkFill

    @Immutable
    data class Gradient(
        val stops: List<Color>,
        val stopPositions: List<Float>,
        val angleDeg: Float,
        val fallback: Color,
    ) : InkFill
}

@Immutable
data class InkPackBackdrop(
    val top: Color,
    val mid: Color,
    val bottom: Color,
)

@Immutable
data class InkPackSlotMap(
    val heading: InkPackSlotSpec,
    val metric: InkPackSlotSpec,
    val assistant: InkPackSlotSpec,
    val thinking: InkPackSlotSpec,
) {
    operator fun get(slot: InkSlot): InkPackSlotSpec = when (slot) {
        InkSlot.Heading -> heading
        InkSlot.Metric -> metric
        InkSlot.Assistant -> assistant
        InkSlot.Thinking -> thinking
    }
}

@Immutable
data class InkPackDefinition(
    val id: String,
    val label: String,
    val scriptName: String,
    val stops: List<Color>,
    val starAccent: Color?,
    val backdrop: InkPackBackdrop?,
    val light: InkPackSlotMap,
    val dark: InkPackSlotMap,
) {
    fun slotsFor(isDark: Boolean): InkPackSlotMap = if (isDark) dark else light
}

/**
 * 风格包最终解析出的 4 槽文字墨水（与 Desktop `ResolvedInkColors` 100% 同构）。
 */
@Immutable
data class ResolvedInkColors(
    val heading: InkFill,
    val metric: InkFill,
    val assistant: InkFill,
    val thinking: InkFill,
)

fun buildSolidInkSlots(
    primaryColor: Color,
    mutedColor: Color,
): ResolvedInkColors = ResolvedInkColors(
    heading = InkFill.Solid(primaryColor),
    metric = InkFill.Solid(primaryColor),
    assistant = InkFill.Solid(primaryColor),
    thinking = InkFill.Solid(mutedColor),
)

fun resolveInkSlots(
    pack: InkPackDefinition,
    isDark: Boolean,
    primaryColor: Color,
    mutedColor: Color,
): ResolvedInkColors {
    val slotMap = pack.slotsFor(isDark)
    fun resolveOne(spec: InkPackSlotSpec): InkFill {
        val fallback = when (spec.tone) {
            InkTone.Primary -> primaryColor
            InkTone.Muted -> mutedColor
        }
        return when (spec) {
            is InkPackSlotSpec.Solid -> InkFill.Solid(fallback)
            is InkPackSlotSpec.Gradient -> InkFill.Gradient(
                stops = spec.stops,
                stopPositions = spec.stopPositions,
                angleDeg = spec.angleDeg,
                fallback = fallback,
            )
        }
    }
    return ResolvedInkColors(
        heading = resolveOne(slotMap.heading),
        metric = resolveOne(slotMap.metric),
        assistant = resolveOne(slotMap.assistant),
        thinking = resolveOne(slotMap.thinking),
    )
}
