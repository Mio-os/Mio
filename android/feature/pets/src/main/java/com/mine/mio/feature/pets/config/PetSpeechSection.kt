package com.mine.mio.feature.pets.config

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.OptionPickerItem
import com.mine.mio.core.designsystem.component.SingleOptionPickerDialog
import com.mine.mio.core.designsystem.component.WideCapsule
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.component.MioSwitch
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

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
            onLongClick = if (state.catalog.loaded && selectedId != null) ({ bind(null) }) else null,
            headlineContent = { Text("绑定 TTS") },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
                    Text("选择桌宠语音播报配置")
                    WideCapsule(
                        text = profile?.displayName,
                        noneText = if (selectedId == null) "未绑定" else "配置已不可用",
                        leadingIcon = LocalMioIconPack.current.resolve(MioIconKey.SettingsVoice),
                    )
                }
            },
        )
        item(
            headlineContent = { Text("任务完成后自动播报") },
            trailingContent = {
                MioSwitch(
                    checked = profile != null && settings.autoSpeak,
                    onCheckedChange = setAutomatic,
                    enabled = profile != null,
                )
            },
        )
    }
    if (choosing) {
        val options = state.ttsProfiles.map { OptionPickerItem(it.id, it.displayName) }
        SingleOptionPickerDialog(
            title = "绑定 TTS",
            options = options,
            selectedId = selectedId,
            onSelect = { bind(it) },
            onDismiss = { choosing = false },
        )
    }
}

@Preview
@Composable
private fun PetSpeechPreview() {
    MioTheme { PetSpeechSection(PetConfigUiState(), {}, {}) }
}
