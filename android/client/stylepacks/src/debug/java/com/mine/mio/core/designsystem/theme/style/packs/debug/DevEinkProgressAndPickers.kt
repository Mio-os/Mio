package com.mine.mio.core.designsystem.theme.style.packs.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DatePickerColors
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput as M3TimeInput
import androidx.compose.material3.TimeInputDefaults
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Locale

private val EinkLinearHeight = 8.dp
private val EinkPickerPad = 14.dp
private val EinkPickerSectionGap = 10.dp
private val EinkPickerRowGap = 8.dp
private val EinkPickerButtonSize = 36.dp
private val EinkPickerValueMinWidth = 64.dp
private val EinkPickerValuePadH = 10.dp
private val EinkPickerValuePadV = 6.dp
private const val EinkLinearIndeterminateStartRatio = 0.25f
private const val EinkLinearIndeterminateWidthRatio = 0.5f

@Composable
internal fun EinkLinearProgressImpl(
    progress: (() -> Float)?,
    modifier: Modifier,
    color: Color,
    trackColor: Color,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val ink = if (color != Color.Unspecified) color else scheme.onSurface
    val paper = if (trackColor != Color.Unspecified) trackColor else scheme.surface
    val barMod = modifier.fillMaxWidth().height(EinkLinearHeight)
    if (progress == null) {
        Box(
            modifier = barMod
                .background(paper, RectangleShape)
                .drawBehind {
                    drawRect(
                        color = ink,
                        topLeft = Offset(size.width * EinkLinearIndeterminateStartRatio, 0f),
                        size = Size(size.width * EinkLinearIndeterminateWidthRatio, size.height),
                    )
                }
                .border(EinkLineThickness, ink, RectangleShape),
        )
        return
    }
    val fraction = progress().coerceIn(0f, 1f)
    Box(
        modifier = barMod
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) }
            .background(paper, RectangleShape)
            .drawBehind {
                if (fraction > 0f) {
                    drawRect(color = ink, size = Size(size.width * fraction, size.height))
                }
            }
            .border(EinkLineThickness, ink, RectangleShape),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EinkDatePickerImpl(
    state: DatePickerState,
    modifier: Modifier,
    colors: DatePickerColors?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val engine = LocalSurfaceEngine.current
    val dividerColor = colors?.dividerColor?.takeOrElse { engine.dividerColor() } ?: engine.dividerColor()
    val headlineColor = colors?.headlineContentColor?.takeOrElse { scheme.onSurface } ?: scheme.onSurface
    val labelColor = colors?.titleContentColor?.takeOrElse { scheme.onSurfaceVariant } ?: scheme.onSurfaceVariant
    val cellBg = scheme.surface
    val selectedDate = remember(state.selectedDateMillis) {
        val millis = state.selectedDateMillis ?: LocalDate.now(ZoneOffset.UTC)
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
    }

    fun commitDate(candidate: LocalDate) {
        if (candidate.year !in state.yearRange) return
        val utcMillis = candidate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        if (!state.selectableDates.isSelectableYear(candidate.year)) return
        if (!state.selectableDates.isSelectableDate(utcMillis)) return
        state.selectedDateMillis = utcMillis
    }

    val formattedIso = remember(selectedDate) {
        String.format(Locale.US, "%04d-%02d-%02d", selectedDate.year, selectedDate.monthValue, selectedDate.dayOfMonth)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .surface(engine.surface(SurfaceSlot.DialogInset, null), RectangleShape)
            .padding(EinkPickerPad),
        verticalArrangement = Arrangement.spacedBy(EinkPickerSectionGap),
    ) {
        Text(
            text = formattedIso,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            color = headlineColor,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(EinkLineThickness)
                .background(dividerColor),
        )
        EinkDateStepperRow(
            label = "年",
            value = String.format(Locale.US, "%04d", selectedDate.year),
            decrementLabel = "减少年份",
            incrementLabel = "增加年份",
            borderColor = dividerColor,
            cellBg = cellBg,
            labelColor = labelColor,
            valueColor = headlineColor,
            onDecrement = {
                val targetYear = (selectedDate.year - 1).coerceIn(state.yearRange.first, state.yearRange.last)
                val maxDay = YearMonth.of(targetYear, selectedDate.monthValue).lengthOfMonth()
                commitDate(LocalDate.of(targetYear, selectedDate.monthValue, selectedDate.dayOfMonth.coerceAtMost(maxDay)))
            },
            onIncrement = {
                val targetYear = (selectedDate.year + 1).coerceIn(state.yearRange.first, state.yearRange.last)
                val maxDay = YearMonth.of(targetYear, selectedDate.monthValue).lengthOfMonth()
                commitDate(LocalDate.of(targetYear, selectedDate.monthValue, selectedDate.dayOfMonth.coerceAtMost(maxDay)))
            },
        )
        EinkDateStepperRow(
            label = "月",
            value = String.format(Locale.US, "%02d", selectedDate.monthValue),
            decrementLabel = "减少月份",
            incrementLabel = "增加月份",
            borderColor = dividerColor,
            cellBg = cellBg,
            labelColor = labelColor,
            valueColor = headlineColor,
            onDecrement = {
                val prev = YearMonth.of(selectedDate.year, selectedDate.monthValue).minusMonths(1)
                commitDate(LocalDate.of(prev.year, prev.monthValue, selectedDate.dayOfMonth.coerceAtMost(prev.lengthOfMonth())))
            },
            onIncrement = {
                val next = YearMonth.of(selectedDate.year, selectedDate.monthValue).plusMonths(1)
                commitDate(LocalDate.of(next.year, next.monthValue, selectedDate.dayOfMonth.coerceAtMost(next.lengthOfMonth())))
            },
        )
        EinkDateStepperRow(
            label = "日",
            value = String.format(Locale.US, "%02d", selectedDate.dayOfMonth),
            decrementLabel = "减少日期",
            incrementLabel = "增加日期",
            borderColor = dividerColor,
            cellBg = cellBg,
            labelColor = labelColor,
            valueColor = headlineColor,
            onDecrement = { commitDate(selectedDate.minusDays(1)) },
            onIncrement = { commitDate(selectedDate.plusDays(1)) },
        )
    }
}

@Composable
private fun EinkDateStepperRow(
    label: String,
    value: String,
    decrementLabel: String,
    incrementLabel: String,
    borderColor: Color,
    cellBg: Color,
    labelColor: Color,
    valueColor: Color,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(EinkPickerRowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = labelColor,
            modifier = Modifier.weight(1f),
        )
        EinkStepperButton(
            symbol = "-",
            accessibilityLabel = decrementLabel,
            borderColor = borderColor,
            backgroundColor = cellBg,
            contentColor = valueColor,
            onClick = onDecrement,
        )
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = EinkPickerValueMinWidth, minHeight = EinkPickerButtonSize)
                .background(cellBg, RectangleShape)
                .border(EinkLineThickness, borderColor, RectangleShape)
                .padding(horizontal = EinkPickerValuePadH, vertical = EinkPickerValuePadV),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = valueColor,
            )
        }
        EinkStepperButton(
            symbol = "+",
            accessibilityLabel = incrementLabel,
            borderColor = borderColor,
            backgroundColor = cellBg,
            contentColor = valueColor,
            onClick = onIncrement,
        )
    }
}

@Composable
private fun EinkStepperButton(
    symbol: String,
    accessibilityLabel: String,
    borderColor: Color,
    backgroundColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(EinkPickerButtonSize)
            .background(backgroundColor, RectangleShape)
            .border(EinkLineThickness, borderColor, RectangleShape)
            .semantics { contentDescription = accessibilityLabel }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = symbol,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = contentColor,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EinkTimePickerImpl(
    state: TimePickerState,
    modifier: Modifier,
    colors: TimePickerColors?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val engine = LocalSurfaceEngine.current
    val borderColor = engine.dividerColor()
    val inputColors = TimeInputDefaults.colors(
        containerColor = colors?.containerColor?.takeOrElse { Color.Transparent } ?: Color.Transparent,
        periodSelectorBorderColor = colors?.periodSelectorBorderColor?.takeOrElse { borderColor } ?: borderColor,
        periodSelectorSelectedContainerColor = colors?.periodSelectorSelectedContainerColor?.takeOrElse { scheme.primaryContainer }
            ?: scheme.primaryContainer,
        periodSelectorContainerColor = colors?.periodSelectorContainerColor?.takeOrElse { scheme.surface }
            ?: scheme.surface,
        periodSelectorSelectedContentColor = colors?.periodSelectorSelectedContentColor?.takeOrElse { scheme.onPrimaryContainer }
            ?: scheme.onPrimaryContainer,
        periodSelectorContentColor = colors?.periodSelectorContentColor?.takeOrElse { scheme.onSurface }
            ?: scheme.onSurface,
        timeTextFieldColors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = colors?.timeSelectorSelectedContainerColor?.takeOrElse { scheme.primaryContainer }
                ?: scheme.primaryContainer,
            unfocusedContainerColor = colors?.timeSelectorContainerColor?.takeOrElse { scheme.surface }
                ?: scheme.surface,
            focusedTextColor = colors?.timeSelectorSelectedContentColor?.takeOrElse { scheme.onPrimaryContainer }
                ?: scheme.onPrimaryContainer,
            unfocusedTextColor = colors?.timeSelectorContentColor?.takeOrElse { scheme.onSurface }
                ?: scheme.onSurface,
            focusedBorderColor = scheme.primary,
            unfocusedBorderColor = borderColor,
            cursorColor = scheme.primary,
        ),
    )
    val sharpShapes = TimeInputDefaults.shapes(
        timeFieldShape = RectangleShape,
        periodSelectorShape = RectangleShape,
    )
    val insetBorder = LocalMioStyleKit.current.borders.hairline
    Box(
        modifier = modifier
            .surface(engine.surface(SurfaceSlot.DialogInset, null), RectangleShape)
            .border(insetBorder, borderColor, RectangleShape)
            .padding(EinkPickerPad),
        contentAlignment = Alignment.Center,
    ) {
        M3TimeInput(
            state = state,
            shapes = sharpShapes,
            colors = inputColors,
        )
    }
}
