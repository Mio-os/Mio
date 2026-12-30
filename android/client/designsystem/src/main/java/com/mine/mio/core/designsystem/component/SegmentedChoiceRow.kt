package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

private val SegmentTrackPad = 4.dp
private val SegmentItemMinHeight = 34.dp
private val SegmentCompactItemMinHeight = 28.dp
private val SegmentItemPadH = 8.dp
private val SegmentLedDotSize = 5.dp
private const val SegmentDisabledAlpha = 0.45f

/** 分段单选行（泛型 · 全 App「N 选 1」分段框唯一插槽），委托当前 [LocalMioStyleKit] 的 `controlRenderer`。 */
@Composable
fun <T> SegmentedChoiceRow(
    options: List<T>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    fullWidth: Boolean = true,
    selectable: (T) -> Boolean = { true },
    label: @Composable (T) -> String,
) {
    LocalMioStyleKit.current.controlRenderer.SingleChoiceSegmented(
        options = options,
        selected = selected,
        onSelect = onSelect,
        modifier = modifier,
        fullWidth = fullWidth,
        selectable = selectable,
        label = label,
    )
}

/** 分段多选行（泛型 · 与单选行共用当前 [LocalMioStyleKit] 的 `controlRenderer` 插槽）。 */
@Composable
fun <T> SegmentedMultiChoiceRow(
    options: List<T>,
    selected: Set<T>,
    onToggle: (T, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (T) -> String,
) {
    LocalMioStyleKit.current.controlRenderer.MultiChoiceSegmented(
        options = options,
        selected = selected,
        onToggle = onToggle,
        modifier = modifier,
        label = label,
    )
}

@Composable
fun SocketSegmentedTrack(
    modifier: Modifier,
    fullWidth: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val engine = LocalSurfaceEngine.current
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val widthMod = if (fullWidth) Modifier.fillMaxWidth() else Modifier
    Row(
        modifier = modifier
            .then(widthMod)
            .surface(engine.surface(SurfaceSlot.ControlInset, null), pillShape)
            .padding(SegmentTrackPad),
        horizontalArrangement = Arrangement.spacedBy(SegmentTrackPad),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
fun SocketSegmentItem(
    text: String,
    active: Boolean,
    enabled: Boolean,
    showAccentDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fullWidth: Boolean = true,
) {
    val engine = LocalSurfaceEngine.current
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    val activeMod = if (active) {
        Modifier.surface(engine.surface(SurfaceSlot.ControlRaised, null), pillShape)
    } else {
        Modifier
    }
    val textColor = when {
        !enabled -> MaterialTheme.styleColors.colorScheme.onSurfaceVariant.copy(alpha = SegmentDisabledAlpha)
        active && showAccentDot -> MaterialTheme.styleColors.colorScheme.primary
        active -> MaterialTheme.styleColors.colorScheme.onSurface
        else -> MaterialTheme.styleColors.colorScheme.onSurfaceVariant
    }
    val minHeight = if (fullWidth) SegmentItemMinHeight else SegmentCompactItemMinHeight
    val innerWidthMod = if (fullWidth) Modifier.fillMaxWidth() else Modifier
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else SegmentDisabledAlpha)
            .defaultMinSize(minHeight = minHeight)
            .then(activeMod),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = innerWidthMod
                .clip(pillShape)
                .semantics { this.selected = active }
                .clickable(enabled = enabled, role = Role.Tab, onClick = onClick)
                .padding(horizontal = SegmentItemPadH, vertical = Dimens.spacingXs),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (active && showAccentDot) {
                val dotColor = MaterialTheme.styleColors.colorScheme.primary
                Box(
                    modifier = Modifier
                        .size(SegmentLedDotSize)
                        .drawBehind { drawCircle(dotColor) },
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
