package com.mine.minechat.feature.pets.config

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

@Composable
internal fun PetSpeechSection(
    state: PetConfigUiState,
    bind: (String?) -> Unit,
    setAutomatic: (Boolean) -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    val settings = state.catalog.settings.speech
    val selectedId = settings.ttsProfileId
    val profile = settings.boundProfile(state.ttsProfiles)
    CardGroup(title = { Text("桌宠播报") }) {
        item(
            onClick = if (state.catalog.loaded) ({ choosing = true }) else null,
            headlineContent = { Text("绑定 TTS") },
            supportingContent = { Text(profile?.displayName ?: if (selectedId == null) "未绑定" else "配置已不可用") },
        )
        item(
            headlineContent = { Text("任务完成后自动播报") },
            trailingContent = {
                Switch(checked = profile != null && settings.autoSpeak,
                    onCheckedChange = setAutomatic, enabled = profile != null)
            },
        )
    }
    if (choosing) {
        val options = state.ttsProfiles.map { OptionPickerItem(it.id, it.displayName) }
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
private fun PetSpeechPreview() {
    MineChatTheme { PetSpeechSection(PetConfigUiState(), {}, {}) }
}
