package com.mine.minechat.feature.pets.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.theme.MineChatTheme

internal data class PetSettingsActions(
    val back: () -> Unit = {},
    val import: () -> Unit = {},
    val selectModel: (String) -> Unit = {},
    val selectAssistant: (String) -> Unit = {},
    val selectSession: (String?) -> Unit = {},
    val save: () -> Unit = {},
    val copyCode: (String) -> Unit = {},
)

private enum class Picker { Model, Assistant, Session }

@Composable
internal fun PetSettingsScreen(state: PetSettingsUiState, focusMissing: Boolean, actions: PetSettingsActions) {
    var picker by rememberSaveable { mutableStateOf<Picker?>(null) }
    var located by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.draft, focusMissing) {
        if (!focusMissing || located || state.draft == null) return@LaunchedEffect
        located = true
        picker = when {
            state.model == null && state.catalog.models.isNotEmpty() -> Picker.Model
            state.model != null && state.assistant == null -> Picker.Assistant
            state.model != null && state.binding == null -> Picker.Session
            else -> null
        }
    }
    SettingsPage(title = "桌宠设置", onBack = actions.back) {
        PetModelSetting(state, actions.import) { picker = Picker.Model }
        PetBindingSettings(state, { picker = Picker.Assistant }, { picker = Picker.Session })
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        state.bindingCode?.let { PetBindingCode(it, actions.copyCode) }
        Button(onClick = actions.save, enabled = state.canSave, modifier = Modifier.fillMaxWidth()) {
            Text(when {
                state.saving -> "保存中"
                state.bindingCode != null -> "已保存"
                else -> "保存绑定"
            })
        }
    }
    picker?.let { PetSettingsPicker(it, state, actions) { picker = null } }
}

@Composable
private fun PetModelSetting(state: PetSettingsUiState, onImport: () -> Unit, onChoose: () -> Unit) {
    EntityCard(
        title = "当前模型",
        subtitle = state.model?.name ?: "选择模型",
        onClick = { if (state.draft != null && !state.busy) onChoose() },
        trailing = {
            TextButton(onClick = onImport, enabled = !state.busy && state.draft != null) {
                Text(if (state.importing) "导入中" else "导入模型")
            }
        },
    )
}

@Composable
private fun PetBindingSettings(state: PetSettingsUiState, onAssistant: () -> Unit, onSession: () -> Unit) {
    EntityCard(
        title = "助手",
        subtitle = state.assistant?.name?.ifBlank { "未命名助手" } ?: "选择助手",
        onClick = { if (state.draft != null && !state.busy) onAssistant() },
    )
    if (state.assistant != null) {
        val title = state.session?.title?.ifBlank { "未命名会话" }
            ?: if (state.draft?.sessionId == null) NewSessionLabel else "选择会话"
        EntityCard(title = "会话", subtitle = title, onClick = { if (!state.busy) onSession() })
    }
}

@Composable
private fun PetBindingCode(code: String, copy: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        Text("绑定码 $code", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { copy(code) }) { Text("复制") }
    }
}

@Composable
private fun PetSettingsPicker(picker: Picker, state: PetSettingsUiState, actions: PetSettingsActions, dismiss: () -> Unit) {
    val (title, options, selected) = when (picker) {
        Picker.Model -> Triple("选择模型", state.catalog.models.map { OptionPickerItem(it.path, it.name) }, state.draft?.modelPath)
        Picker.Assistant -> Triple("选择助手", state.catalog.assistants.map {
            OptionPickerItem(it.id, it.name.ifBlank { "未命名助手" })
        }, state.draft?.assistantId)
        Picker.Session -> Triple("选择会话", listOf(OptionPickerItem(NewSession, NewSessionLabel)) + state.sessions.map {
            OptionPickerItem(it.id, it.title.ifBlank { "未命名会话" })
        }, state.draft?.sessionId ?: NewSession)
    }
    SingleOptionPickerDialog(
        title = title, options = options, selectedId = selected, emptyMessage = "暂无", onDismiss = dismiss,
        onSelect = { id ->
            when (picker) {
                Picker.Model -> actions.selectModel(id)
                Picker.Assistant -> actions.selectAssistant(id)
                Picker.Session -> actions.selectSession(id.takeUnless { it == NewSession })
            }
        },
    )
}

private const val NewSession = ""
private const val NewSessionLabel = "首次发送时新建桌宠会话"

@Preview
@Composable
private fun PetSettingsPreview() {
    MineChatTheme { PetSettingsScreen(PetSettingsUiState(), false, PetSettingsActions()) }
}
