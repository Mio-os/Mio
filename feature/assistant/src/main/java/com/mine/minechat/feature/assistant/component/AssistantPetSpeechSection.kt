package com.mine.minechat.feature.assistant.component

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
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.PetSpeechSettings
import com.mine.minechat.feature.assistant.AssistantPetSpeechUiState

@Composable
internal fun AssistantPetSpeechSection(
    state: AssistantPetSpeechUiState,
    bind: (String?) -> Unit,
    setAutomatic: (Boolean) -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    val settings = state.settings
    val selectedId = settings?.ttsProfileId
    val profile = settings?.boundProfile(state.profiles)
    CardGroup(title = { Text("桌宠播报") }) {
        item(
            onClick = settings?.let { { choosing = true } },
            headlineContent = { Text("绑定 TTS") },
            supportingContent = { Text(profile?.displayName ?: if (selectedId == null) "未绑定" else "配置已不可用") },
        )
        item(
            headlineContent = { Text("任务完成后自动播报") },
            trailingContent = {
                Switch(checked = profile != null && settings?.autoSpeak == true,
                    onCheckedChange = setAutomatic, enabled = profile != null)
            },
        )
        state.error?.let { error ->
            item(headlineContent = { Text(error, color = MaterialTheme.textColors.danger) })
        }
    }
    if (choosing) {
        val options = state.profiles.map { OptionPickerItem(it.id, it.displayName) }
        SingleOptionPickerDialog(
            title = "绑定 TTS",
            options = if (selectedId == null) options else listOf(OptionPickerItem(Unbound, "取消绑定")) + options,
            selectedId = selectedId,
            onSelect = { bind(it.takeUnless { id -> id == Unbound }) },
            onDismiss = { choosing = false },
            emptyMessage = "暂无可用 TTS，请到「设置 › 提供商 › TTS」配置",
        )
    }
}

private const val Unbound = ""

@Preview
@Composable
private fun AssistantPetSpeechPreview() {
    MineChatTheme { AssistantPetSpeechSection(AssistantPetSpeechUiState(PetSpeechSettings()), {}, {}) }
}
