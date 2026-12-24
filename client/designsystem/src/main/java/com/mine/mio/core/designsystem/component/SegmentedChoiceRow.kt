package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MultiChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.ControlSkin
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface

private val SegmentTrackPad = 4.dp
private val SegmentItemMinHeight = Dimens.touchTargetMin
private val SegmentItemPadH = 8.dp
private val SegmentLedDotSize = 5.dp
private const val SegmentDisabledAlpha = 0.45f

// 分段单选行（泛型 · 全 App「N 选 1」分段框唯一插槽）：
// - ControlSkin.Material：标准 Material 3 SingleChoiceSegmentedButtonRow；
// - ControlSkin.TactileMonolith / LiquidCrystal：ControlInset 凹槽轨道 + ControlRaised 选中滑块（按协议点亮 5dp LED）。
@Composable
fun <T> SegmentedChoiceRow(
    options: List<T>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    selectable: (T) -> Boolean = { true },
    label: @Composable (T) -> String,
) {
    val controlTheme = LocalMioStyleKit.current.controlTheme
    if (controlTheme.skin == ControlSkin.Material) {
        SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
            options.forEachIndexed { index, option ->
                SegmentedButton(
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                    icon = {},
                    label = {
                        Text(
                            text = label(option),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    selected = option == selected,
                    enabled = selectable(option),
                    onClick = { onSelect(option) },
                )
            }
        }
        return
    }
    SocketSegmentedTrack(modifier = modifier) {
        options.forEach { option ->
            SocketSegmentItem(
                text = label(option),
                active = option == selected,
                enabled = selectable(option),
                showAccentDot = controlTheme.accentIndicatorDot,
                onClick = { onSelect(option) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

// 分段多选行（泛型 · 与单选行共用同一 CPU 控件插槽协议）
@Composable
fun <T> SegmentedMultiChoiceRow(
    options: List<T>,
    selected: Set<T>,
    onToggle: (T, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (T) -> String,
) {
    val controlTheme = LocalMioStyleKit.current.controlTheme
    if (controlTheme.skin == ControlSkin.Material) {
        MultiChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
            options.forEachIndexed { index, option ->
                SegmentedButton(
                    checked = option in selected,
                    onCheckedChange = { onToggle(option, it) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                    icon = {},
                    label = {
                        Text(
                            text = label(option),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
        return
    }
    SocketSegmentedTrack(modifier = modifier) {
        options.forEach { option ->
            val checked = option in selected
            SocketSegmentItem(
                text = label(option),
                active = checked,
                enabled = true,
                showAccentDot = controlTheme.accentIndicatorDot,
                onClick = { onToggle(option, !checked) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SocketSegmentedTrack(
    modifier: Modifier,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .surface(engine.surface(SurfaceSlot.ControlInset, null), CircleShape)
            .padding(SegmentTrackPad),
        horizontalArrangement = Arrangement.spacedBy(SegmentTrackPad),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun SocketSegmentItem(
    text: String,
    active: Boolean,
    enabled: Boolean,
    showAccentDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val engine = LocalSurfaceEngine.current
    val activeMod = if (active) {
        Modifier.surface(engine.surface(SurfaceSlot.ControlRaised, null), CircleShape)
    } else {
        Modifier
    }
    val textColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant
        active && showAccentDot -> MaterialTheme.colorScheme.primary
        active -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else SegmentDisabledAlpha)
            .defaultMinSize(minHeight = SegmentItemMinHeight)
            .then(activeMod),
        contentAlignment = Alignment.Center,
        propagateMinConstraints = true,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .semantics { this.selected = active }
                .clickable(enabled = enabled, role = Role.Tab, onClick = onClick)
                .padding(horizontal = SegmentItemPadH, vertical = Dimens.spacingXs),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (active && showAccentDot) {
                Box(
                    modifier = Modifier
                        .size(SegmentLedDotSize)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                color = textColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SegmentedChoiceRowPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            var single by remember { mutableStateOf("OpenAI 兼容") }
            SegmentedChoiceRow(
                options = listOf("OpenAI 兼容", "Google", "Claude"),
                selected = single,
                onSelect = { single = it },
                label = { it },
            )
            var multi by remember { mutableStateOf(setOf("文本")) }
            SegmentedMultiChoiceRow(
                options = listOf("文本", "图像"),
                selected = multi,
                onToggle = { v, on -> multi = if (on) multi + v else multi - v },
                label = { it },
            )
        }
    }
}
