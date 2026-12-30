package com.mine.mio.feature.pets.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SegmentedChoiceRow
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.core.designsystem.component.WideCapsule
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.PET_SIZE_PERCENT_DEFAULT
import com.mine.mio.core.model.PET_SIZE_PERCENT_MAX
import com.mine.mio.core.model.PET_SIZE_PERCENT_MIN
import com.mine.mio.core.model.PET_SIZE_PERCENT_STEP
import kotlin.math.roundToInt
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MioSlider

private sealed interface TargetPicker {
    data class Assistant(val mode: PetTargetMode) : TargetPicker
    data class Session(val assistantId: String) : TargetPicker
}

private const val PetSizeSliderSteps =
    (PET_SIZE_PERCENT_MAX - PET_SIZE_PERCENT_MIN) / PET_SIZE_PERCENT_STEP - 1

@Composable
internal fun PetConfigScreen(
    state: PetConfigUiState,
    onBack: () -> Unit,
    onBind: (String, String?) -> Unit,
    onSizePercent: (Int) -> Unit,
    onAutoRoam: (Boolean) -> Unit,
    onShowInApp: (Boolean) -> Unit,
    onShowOutsideApp: (Boolean) -> Unit,
    onBindTts: (String?) -> Unit,
    onAutoSpeak: (Boolean) -> Unit,
) {
    var picker by remember { mutableStateOf<TargetPicker?>(null) }
    SettingsPage(title = "桌宠配置", onBack = onBack) {
        PetTargetGroup(state) { picker = TargetPicker.Assistant(it) }
        PetSpeechSection(state, onBindTts, onAutoSpeak)
        PetOptionsGroup(state, onShowInApp, onShowOutsideApp, onAutoRoam, onSizePercent)
        state.error?.let { Text(it, color = MaterialTheme.textColors.danger) }
    }
    picker?.let { active ->
        PetTargetDialog(active, state, onBind, { picker = TargetPicker.Session(it) }) {
            if (picker == active) picker = null
        }
    }
}

@Composable
private fun PetTargetGroup(state: PetConfigUiState, onPick: (PetTargetMode) -> Unit) {
    CardGroup(title = { Text("绑定") }) {
        item(headlineContent = {
            SegmentedChoiceRow(
                options = PetTargetMode.entries,
                selected = state.mode,
                label = { it.label },
                selectable = { state.catalog.loaded },
                onSelect = onPick,
            )
        })
        item(
            onClick = state.mode?.let { mode -> { onPick(mode) } },
            headlineContent = { Text("绑定目标") },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    Text(
                        when (state.mode) {
                            PetTargetMode.Assistant -> "重开应用后首次发送新建会话"
                            PetTargetMode.Session -> "任务始终发送到指定会话"
                            null -> "选择桌宠任务的去向"
                        },
                    )
                    WideCapsule(
                        text = state.targetLabel,
                        noneText = if (state.binding == null) "选择助手或会话" else "目标已不可用",
                        leadingIcon = LocalMioIconPack.current.resolve(MioIconKey.SettingsAssistant),
                    )
                }
            },
        )
    }
}

@Composable
private fun PetOptionsGroup(
    state: PetConfigUiState,
    onShowInApp: (Boolean) -> Unit,
    onShowOutsideApp: (Boolean) -> Unit,
    onAutoRoam: (Boolean) -> Unit,
    onSizePercent: (Int) -> Unit,
) {
    val settings = state.catalog.settings
    val loaded = state.catalog.loaded
    var sliderPercent by remember { mutableIntStateOf(settings.effectiveSizePercent) }
    LaunchedEffect(settings.effectiveSizePercent) {
        sliderPercent = settings.effectiveSizePercent
    }
    CardGroup(title = { Text("运行配置") }) {
        item(
            headlineContent = { Text("应用内显示") },
            supportingContent = { Text("在软件顶层显示，切到后台后隐藏") },
            trailingContent = {
                MioSwitch(checked = settings.showInApp, onCheckedChange = onShowInApp, enabled = loaded)
            },
        )
        item(
            headlineContent = { Text("应用外显示") },
            supportingContent = { Text("切到后台时转为系统悬浮窗") },
            trailingContent = {
                MioSwitch(checked = settings.showOutsideApp, onCheckedChange = onShowOutsideApp, enabled = loaded)
            },
        )
        item(
            headlineContent = { Text("自主漫游") },
            supportingContent = { Text("空闲时自由走动与爬边") },
            trailingContent = {
                MioSwitch(checked = settings.autoRoam, onCheckedChange = onAutoRoam, enabled = loaded)
            },
        )
        item(
            headlineContent = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("桌宠尺寸")
                    Text(
                        text = "$sliderPercent%",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.styleColors.colorScheme.primary,
                    )
                }
            },
            supportingContent = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    MioSlider(
                        value = sliderPercent.toFloat(),
                        onValueChange = { raw ->
                            val snapped = ((raw / PET_SIZE_PERCENT_STEP).roundToInt() * PET_SIZE_PERCENT_STEP)
                                .coerceIn(PET_SIZE_PERCENT_MIN, PET_SIZE_PERCENT_MAX)
                            sliderPercent = snapped
                        },
                        onValueChangeFinished = { onSizePercent(sliderPercent) },
                        valueRange = PET_SIZE_PERCENT_MIN.toFloat()..PET_SIZE_PERCENT_MAX.toFloat(),
                        steps = PetSizeSliderSteps,
                        enabled = loaded,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "$PET_SIZE_PERCENT_MIN%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.textColors.secondary,
                        )
                        Text(
                            text = "默认 $PET_SIZE_PERCENT_DEFAULT%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.textColors.secondary,
                        )
                        Text(
                            text = "$PET_SIZE_PERCENT_MAX%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.textColors.secondary,
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun PetTargetDialog(
    picker: TargetPicker,
    state: PetConfigUiState,
    onBind: (String, String?) -> Unit,
    onChooseSession: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    when (picker) {
        is TargetPicker.Assistant -> SingleOptionPickerDialog(
            title = "选择助手",
            options = state.catalog.assistants.map { OptionPickerItem(it.id, it.name.ifBlank { "未命名助手" }) },
            selectedId = state.binding?.assistantId,
            onSelect = { id -> if (picker.mode == PetTargetMode.Assistant) onBind(id, null) else onChooseSession(id) },
            onDismiss = onDismiss,
        )
        is TargetPicker.Session -> SingleOptionPickerDialog(
            title = "选择会话",
            options = state.catalog.sessions.filter { it.assistantId == picker.assistantId }.map {
                OptionPickerItem(it.id, it.title.ifBlank { "未命名会话" })
            },
            selectedId = state.binding?.sessionId,
            onSelect = { onBind(picker.assistantId, it) },
            onDismiss = onDismiss,
        )
    }
}

@Preview
@Composable
private fun PetConfigPreview() {
    MioTheme { PetConfigScreen(PetConfigUiState(), {}, { _, _ -> }, {}, {}, {}, {}, {}, {}) }
}
