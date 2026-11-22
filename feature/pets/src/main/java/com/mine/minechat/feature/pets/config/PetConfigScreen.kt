package com.mine.minechat.feature.pets.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SegmentedChoiceRow
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.component.WideCapsule
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.PetRenderResolution

private sealed interface TargetPicker {
    data class Assistant(val mode: PetTargetMode) : TargetPicker
    data class Session(val assistantId: String) : TargetPicker
}

@Composable
internal fun PetConfigScreen(
    state: PetConfigUiState,
    onBack: () -> Unit,
    onBind: (String, String?) -> Unit,
    onResolution: (PetRenderResolution) -> Unit,
    onShowInApp: (Boolean) -> Unit,
    onShowOutsideApp: (Boolean) -> Unit,
    onBindTts: (String?) -> Unit,
    onAutoSpeak: (Boolean) -> Unit,
) {
    var picker by remember { mutableStateOf<TargetPicker?>(null) }
    var chooseResolution by remember { mutableStateOf(false) }
    SettingsPage(title = "桌宠配置", onBack = onBack) {
        PetTargetGroup(state) { picker = TargetPicker.Assistant(it) }
        PetSpeechSection(state, onBindTts, onAutoSpeak)
        PetOptionsGroup(state, onShowInApp, onShowOutsideApp) { chooseResolution = true }
        state.error?.let { Text(it, color = MaterialTheme.textColors.danger) }
    }
    picker?.let { active ->
        PetTargetDialog(active, state, onBind, { picker = TargetPicker.Session(it) }) {
            if (picker == active) picker = null
        }
    }
    if (chooseResolution) {
        SingleOptionPickerDialog(
            title = "渲染分辨率",
            options = PetRenderResolution.entries.map { OptionPickerItem(it.name, it.label()) },
            selectedId = state.catalog.settings.resolution.name,
            onSelect = { onResolution(PetRenderResolution.valueOf(it)) },
            onDismiss = { chooseResolution = false },
        )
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
                    WideCapsule(text = state.targetLabel, noneText = if (state.binding == null) "选择助手或会话" else "目标已不可用")
                    Text(when (state.mode) {
                        PetTargetMode.Assistant -> "每次完全重开 App 后，首次发送新建会话"
                        PetTargetMode.Session -> "任务始终发送到指定会话"
                        null -> "选择桌宠任务的去向"
                    })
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
    onResolution: () -> Unit,
) {
    val settings = state.catalog.settings
    val loaded = state.catalog.loaded
    CardGroup(title = { Text("运行配置") }) {
        item(
            headlineContent = { Text("应用内显示") },
            supportingContent = { Text("在软件顶层显示，切到后台后隐藏") },
            trailingContent = {
                Switch(checked = settings.showInApp, onCheckedChange = onShowInApp, enabled = loaded)
            },
        )
        item(
            headlineContent = { Text("应用外显示") },
            supportingContent = { Text("切到后台时转为系统悬浮窗") },
            trailingContent = {
                Switch(checked = settings.showOutsideApp, onCheckedChange = onShowOutsideApp, enabled = loaded)
            },
        )
        item(
            onClick = onResolution,
            headlineContent = { Text("渲染分辨率") },
            supportingContent = { Text(settings.resolution.label()) },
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
            onDismiss = onDismiss, emptyMessage = "暂无",
        )
        is TargetPicker.Session -> SingleOptionPickerDialog(
            title = "选择会话",
            options = state.catalog.sessions.filter { it.assistantId == picker.assistantId }.map {
                OptionPickerItem(it.id, it.title.ifBlank { "未命名会话" })
            },
            selectedId = state.binding?.sessionId,
            onSelect = { onBind(picker.assistantId, it) },
            onDismiss = onDismiss, emptyMessage = "暂无",
        )
    }
}

private fun PetRenderResolution.label(): String = pixels?.let { "$it × $it" } ?: "跟随显示"

@Preview
@Composable
private fun PetConfigPreview() {
    MineChatTheme { PetConfigScreen(PetConfigUiState(), {}, { _, _ -> }, {}, {}, {}, {}, {}) }
}
