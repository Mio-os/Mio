package com.mine.mio.core.color

import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.BaseFlowColors
import com.mine.mio.core.designsystem.theme.InkPackBackdrop
import com.mine.mio.core.designsystem.theme.InkPackDefinition
import com.mine.mio.core.designsystem.theme.InkPackId
import com.mine.mio.core.designsystem.theme.InkPackSlotMap
import com.mine.mio.core.designsystem.theme.InkPackSlotSpec
import com.mine.mio.core.designsystem.theme.InkTone

private val LightFlowBaseline = BaseFlowColors(
    active = Color(0xFF2563EB),
    wait = Color(0xFFD97706),
    thinking = Color(0xFF7C5CBF),
    subagent = Color(0xFF0F766E),
    pinGlow = Color(0xFF2563EB),
)

private val DarkFlowBaseline = BaseFlowColors(
    active = Color(0xFF60A5FA),
    wait = Color(0xFFFBBF24),
    thinking = Color(0xFFB794F6),
    subagent = Color(0xFF2DD4BF),
    pinGlow = Color(0xFF60A5FA),
)

/** L1 浅色 5 槽实况拓扑纯色流色（与 Desktop 100% 等值）。 */
fun lightFlowColors(): BaseFlowColors = LightFlowBaseline

/** L1 深色 5 槽实况拓扑纯色流色（与 Desktop 100% 等值）。 */
fun darkFlowColors(): BaseFlowColors = DarkFlowBaseline

private val SolidStandardSlots = InkPackSlotMap(
    heading = InkPackSlotSpec.Solid(InkTone.Primary),
    metric = InkPackSlotSpec.Solid(InkTone.Primary),
    assistant = InkPackSlotSpec.Solid(InkTone.Primary),
    thinking = InkPackSlotSpec.Solid(InkTone.Muted),
)

private val StandardInkPack = InkPackDefinition(
    id = InkPackId.STANDARD,
    label = "主题纯色",
    scriptName = "Standard",
    stops = emptyList(),
    starAccent = null,
    backdrop = null,
    light = SolidStandardSlots,
    dark = SolidStandardSlots,
)

private val SunsetSilkInkPack = InkPackDefinition(
    id = InkPackId.SUNSET_SILK,
    label = "落日绯金",
    scriptName = "Sunset Silk",
    stops = listOf(Color(0xFFE4906E), Color(0xFFF4C08E), Color(0xFFE58BA6)),
    starAccent = Color(0xFFF4C08E),
    backdrop = InkPackBackdrop(
        top = Color(0xFFD9B0A6),
        mid = Color(0xFF8B4D4E),
        bottom = Color(0xFF421D27),
    ),
    light = InkPackSlotMap(
        heading = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFFA34525), Color(0xFFC96442), Color(0xFFA63B68)),
            stopPositions = listOf(0f, 0.55f, 1f),
            angleDeg = 110f,
            tone = InkTone.Primary,
        ),
        metric = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFFB84A27), Color(0xFFD97943), Color(0xFFB2406E)),
            stopPositions = listOf(0f, 0.58f, 1f),
            angleDeg = 120f,
            tone = InkTone.Primary,
        ),
        assistant = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFF2D2420), Color(0xFF6D3422), Color(0xFF3D2832)),
            stopPositions = listOf(0f, 0.52f, 1f),
            angleDeg = 135f,
            tone = InkTone.Primary,
        ),
        thinking = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFF7D594B), Color(0xFF9E634D), Color(0xFF7C5868)),
            stopPositions = listOf(0f, 0.60f, 1f),
            angleDeg = 120f,
            tone = InkTone.Muted,
        ),
    ),
    dark = InkPackSlotMap(
        heading = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFFF6EDE4), Color(0xFFF2B08F), Color(0xFFF09FB8)),
            stopPositions = listOf(0f, 0.55f, 1f),
            angleDeg = 110f,
            tone = InkTone.Primary,
        ),
        metric = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFFFFE6D4), Color(0xFFF3A982), Color(0xFFF199B6)),
            stopPositions = listOf(0f, 0.55f, 1f),
            angleDeg = 120f,
            tone = InkTone.Primary,
        ),
        assistant = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFFF5EFE8), Color(0xFFF5CBB6), Color(0xFFECC4D4)),
            stopPositions = listOf(0f, 0.55f, 1f),
            angleDeg = 135f,
            tone = InkTone.Primary,
        ),
        thinking = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFFCFC4BC), Color(0xFFDCA894), Color(0xFFCFA2B6)),
            stopPositions = listOf(0f, 0.55f, 1f),
            angleDeg = 120f,
            tone = InkTone.Muted,
        ),
    ),
)

private val AuroraMistInkPack = InkPackDefinition(
    id = InkPackId.AURORA_MIST,
    label = "极光流彩",
    scriptName = "Aurora Mist",
    stops = listOf(Color(0xFF7CB8F7), Color(0xFFB49DF8), Color(0xFF8CE2C8)),
    starAccent = Color(0xFFB49DF8),
    backdrop = InkPackBackdrop(
        top = Color(0xFF9EB7D8),
        mid = Color(0xFF4F4A84),
        bottom = Color(0xFF211E44),
    ),
    light = InkPackSlotMap(
        heading = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFF2457A7), Color(0xFF6346B5), Color(0xFF1E7A6C)),
            stopPositions = listOf(0f, 0.55f, 1f),
            angleDeg = 110f,
            tone = InkTone.Primary,
        ),
        metric = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFF2A63BC), Color(0xFF714BC6), Color(0xFF1E8271)),
            stopPositions = listOf(0f, 0.55f, 1f),
            angleDeg = 120f,
            tone = InkTone.Primary,
        ),
        assistant = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFF1E2838), Color(0xFF3F3268), Color(0xFF1E3E39)),
            stopPositions = listOf(0f, 0.52f, 1f),
            angleDeg = 135f,
            tone = InkTone.Primary,
        ),
        thinking = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFF4E6482), Color(0xFF6D5B94), Color(0xFF47746B)),
            stopPositions = listOf(0f, 0.58f, 1f),
            angleDeg = 120f,
            tone = InkTone.Muted,
        ),
    ),
    dark = InkPackSlotMap(
        heading = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFFD9EBFF), Color(0xFFC8B7FF), Color(0xFFA6F0DC)),
            stopPositions = listOf(0f, 0.52f, 1f),
            angleDeg = 110f,
            tone = InkTone.Primary,
        ),
        metric = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFF9FD0FF), Color(0xFFC4AEFF), Color(0xFF92ECD4)),
            stopPositions = listOf(0f, 0.52f, 1f),
            angleDeg = 120f,
            tone = InkTone.Primary,
        ),
        assistant = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFFE8F1FC), Color(0xFFDDD3FA), Color(0xFFD2F4EA)),
            stopPositions = listOf(0f, 0.55f, 1f),
            angleDeg = 135f,
            tone = InkTone.Primary,
        ),
        thinking = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFFA9BFD8), Color(0xFFBDB2DC), Color(0xFF9FD0C3)),
            stopPositions = listOf(0f, 0.55f, 1f),
            angleDeg = 120f,
            tone = InkTone.Muted,
        ),
    ),
)

private val JadeInkPack = InkPackDefinition(
    id = InkPackId.JADE_INK,
    label = "松烟青岚",
    scriptName = "Jade Ink",
    stops = listOf(Color(0xFF4D9E86), Color(0xFF86C5B2), Color(0xFFA6C8E2)),
    starAccent = Color(0xFF86C5B2),
    backdrop = InkPackBackdrop(
        top = Color(0xFF98C4BF),
        mid = Color(0xFF3B6B6B),
        bottom = Color(0xFF173438),
    ),
    light = InkPackSlotMap(
        heading = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFF1E5D4B), Color(0xFF2E7D68), Color(0xFF2F6086)),
            stopPositions = listOf(0f, 0.56f, 1f),
            angleDeg = 110f,
            tone = InkTone.Primary,
        ),
        metric = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFF1B6852), Color(0xFF378A72), Color(0xFF2E6A94)),
            stopPositions = listOf(0f, 0.58f, 1f),
            angleDeg = 120f,
            tone = InkTone.Primary,
        ),
        assistant = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFF1C2B27), Color(0xFF264A40), Color(0xFF233849)),
            stopPositions = listOf(0f, 0.55f, 1f),
            angleDeg = 135f,
            tone = InkTone.Primary,
        ),
        thinking = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFF4E6D64), Color(0xFF5B7E74), Color(0xFF546F84)),
            stopPositions = listOf(0f, 0.58f, 1f),
            angleDeg = 120f,
            tone = InkTone.Muted,
        ),
    ),
    dark = InkPackSlotMap(
        heading = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFFE2F5EE), Color(0xFF99DEC9), Color(0xFFB5D9F2)),
            stopPositions = listOf(0f, 0.55f, 1f),
            angleDeg = 110f,
            tone = InkTone.Primary,
        ),
        metric = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFFC7F2E3), Color(0xFF86D6BE), Color(0xFFA1CFF0)),
            stopPositions = listOf(0f, 0.55f, 1f),
            angleDeg = 120f,
            tone = InkTone.Primary,
        ),
        assistant = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFFECF5F2), Color(0xFFC7E8DE), Color(0xFFD2E6F5)),
            stopPositions = listOf(0f, 0.55f, 1f),
            angleDeg = 135f,
            tone = InkTone.Primary,
        ),
        thinking = InkPackSlotSpec.Gradient(
            stops = listOf(Color(0xFFAECAC1), Color(0xFF96BFB2), Color(0xFFA5BDD1)),
            stopPositions = listOf(0f, 0.55f, 1f),
            angleDeg = 120f,
            tone = InkTone.Muted,
        ),
    ),
)

/** 与 Desktop `desktop/src/designsystem/color/inkEngine.ts` 100% 同源的 4 套内置文字墨水包。 */
val BuiltInInkPacks: List<InkPackDefinition> = listOf(
    StandardInkPack,
    SunsetSilkInkPack,
    AuroraMistInkPack,
    JadeInkPack,
)

private val BuiltInInkPackById: Map<String, InkPackDefinition> = BuiltInInkPacks.associateBy { it.id }

fun findBuiltInInkPack(id: String): InkPackDefinition? = BuiltInInkPackById[id]

fun resolveBuiltInInkPack(id: String): InkPackDefinition = BuiltInInkPackById[id] ?: StandardInkPack
