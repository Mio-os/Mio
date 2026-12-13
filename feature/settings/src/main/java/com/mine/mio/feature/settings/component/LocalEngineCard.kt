package com.mine.mio.feature.settings.component

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.rememberVibrator
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.solidStyle
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.settings.R

private val LocalEngineCardCorner = 12.dp
private val EngineChipCellWidth = 56.dp
private val EngineChipPad = 3.dp
private val EngineChipWidth = EngineChipCellWidth * 2 + EngineChipPad * 2
private val EngineChipHeight = 32.dp
private const val EngineSwitchHapticMs = 25L

private enum class LocalEngineOption(
    val useRust: Boolean,
    @param:StringRes val labelRes: Int,
) {
    Jvm(useRust = false, labelRes = R.string.settings_local_engine_jvm),
    Rust(useRust = true, labelRes = R.string.settings_local_engine_rust),
}

// 本机内核选择卡：对齐「通用设置 → 颜色模式」的胶囊点选风格，内置 JVM / Rust 两套本机引擎。
@Composable
internal fun LocalEngineCard(
    useRustEngine: Boolean,
    rustAvailable: Boolean,
    busy: Boolean,
    onSelectRustEngine: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val supportingText = when {
        busy -> stringResource(R.string.settings_local_engine_switching)
        !rustAvailable && !useRustEngine -> stringResource(R.string.settings_local_engine_rust_unavailable)
        useRustEngine -> stringResource(R.string.settings_local_engine_rust_desc)
        else -> stringResource(R.string.settings_local_engine_jvm_desc)
    }

    CardGroup(
        modifier = modifier,
        outerCorner = LocalEngineCardCorner,
    ) {
        item(
            leadingContent = {
                Icon(
                    imageVector = AppIcons.Settings_Developer,
                    contentDescription = null,
                    modifier = Modifier.size(Dimens.iconMedium),
                    tint = MaterialTheme.colorScheme.primary,
                )
            },
            headlineContent = { Text(stringResource(R.string.settings_local_engine_title)) },
            supportingContent = { Text(supportingText) },
            trailingContent = {
                LocalEngineChip(
                    useRustEngine = useRustEngine,
                    rustAvailable = rustAvailable,
                    enabled = !busy,
                    onSelectRustEngine = onSelectRustEngine,
                )
            },
        )
    }
}

// 本机引擎二态分段胶囊（同源 ColorModeChip：高阻尼弹簧滑块 + 点选/轻滑切换 + 震动反馈）。
@Composable
internal fun LocalEngineChip(
    useRustEngine: Boolean,
    rustAvailable: Boolean,
    enabled: Boolean,
    onSelectRustEngine: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val vibrate = rememberVibrator()
    val options = LocalEngineOption.entries
    val currentIndex = if (useRustEngine) 1 else 0
    val indicatorOffset by animateDpAsState(
        targetValue = EngineChipCellWidth * currentIndex,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 520f),
        label = "local_engine_indicator",
    )

    Box(
        modifier = modifier
            .width(EngineChipWidth)
            .height(EngineChipHeight)
            .clip(CircleShape)
            .surface(solidStyle(SchemeColorSlot.SurfaceContainer), CircleShape)
            .pointerInput(useRustEngine, rustAvailable, enabled) {
                var accumDx = 0f
                detectHorizontalDragGestures(
                    onDragStart = { accumDx = 0f },
                ) { _, dragAmount ->
                    if (!enabled) return@detectHorizontalDragGestures
                    accumDx += dragAmount
                    val thresholdPx = EngineChipCellWidth.toPx() * 0.55f
                    if (accumDx > thresholdPx && !useRustEngine && rustAvailable) {
                        accumDx = 0f
                        vibrate(EngineSwitchHapticMs)
                        onSelectRustEngine(true)
                    } else if (accumDx < -thresholdPx && useRustEngine) {
                        accumDx = 0f
                        vibrate(EngineSwitchHapticMs)
                        onSelectRustEngine(false)
                    }
                }
            }
            .padding(EngineChipPad),
    ) {
        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(EngineChipCellWidth)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceBright),
        )
        Row(modifier = Modifier.matchParentSize()) {
            options.forEach { option ->
                val isSelected = option.useRust == useRustEngine
                val optionEnabled = enabled && (!option.useRust || rustAvailable)
                val label = stringResource(option.labelRes)
                val targetColor = when {
                    isSelected -> MaterialTheme.textColors.link
                    !optionEnabled -> MaterialTheme.textColors.disabled
                    else -> MaterialTheme.textColors.tertiary
                }
                val textColor by animateColorAsState(
                    targetValue = targetColor,
                    animationSpec = spring(dampingRatio = 0.9f, stiffness = 520f),
                    label = "local_engine_text_color",
                )
                Box(
                    modifier = Modifier
                        .width(EngineChipCellWidth)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .semantics { selected = isSelected }
                        .clickable(
                            enabled = optionEnabled,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onClick = {
                                if (!isSelected) {
                                    vibrate(EngineSwitchHapticMs)
                                    onSelectRustEngine(option.useRust)
                                }
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = textColor,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun LocalEngineCardPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        ) {
            LocalEngineCard(
                useRustEngine = false,
                rustAvailable = true,
                busy = false,
                onSelectRustEngine = {},
            )
            LocalEngineCard(
                useRustEngine = true,
                rustAvailable = true,
                busy = false,
                onSelectRustEngine = {},
            )
            LocalEngineCard(
                useRustEngine = false,
                rustAvailable = false,
                busy = false,
                onSelectRustEngine = {},
            )
        }
    }
}
