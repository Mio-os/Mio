package com.mine.minechat.feature.voice

import androidx.compose.runtime.*
import androidx.compose.material3.Text
import com.mine.minechat.core.designsystem.component.ReadOnlyFieldRow
import com.mine.minechat.core.domain.repository.GeminiVoice
import com.mine.minechat.core.domain.repository.GeminiVoicesRepository
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.feature.voice.component.GeminiVoicePickerSheet
import com.mine.minechat.feature.voice.component.GeminiVoiceReplicationSheet
import org.koin.compose.koinInject

@Composable
internal fun GeminiVoiceField(
    profile: VoiceProfile,
    select: suspend (VoiceProfile, GeminiVoice) -> Boolean,
    repository: GeminiVoicesRepository = koinInject(),
) = key(profile.id, profile.effectiveBaseUrl, profile.apiKey) {
    val scope = rememberCoroutineScope()
    val library = remember { GeminiVoiceLibrary(scope, repository, profile, select) }
    val state by library.ui.collectAsState()
    ReadOnlyFieldRow(label = "音色", value = profile.voiceDisplayName.ifBlank { profile.effectiveVoice },
        onClick = { library.open(VoicePanel.Picker) })
    if (state.complete && profile.effectiveVoice.startsWith("voice_") && state.voices.orEmpty().none { it.id == profile.effectiveVoice }) {
        Text("音色已失效，请重新选择")
    }
    if (state.panel == VoicePanel.Picker) GeminiVoicePickerSheet(profile, state, library)
    if (state.panel == VoicePanel.Replication) GeminiVoiceReplicationSheet(state, library)
}
