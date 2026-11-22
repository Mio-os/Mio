package com.mine.minechat.feature.pets.config

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.PetSettingsRepository
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetRenderResolution
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.pets.PetConfiguration
import com.mine.minechat.feature.pets.PetsCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal data class PetConfigUiState(
    val catalog: PetsCatalog = PetsCatalog(),
    val ttsProfiles: List<VoiceProfile> = emptyList(),
    val error: String? = null,
) {
    val binding get() = catalog.settings.binding
    val mode get() = binding?.let { if (it.sessionId == null) PetTargetMode.Assistant else PetTargetMode.Session }
    val targetLabel get() = when (mode) {
        PetTargetMode.Assistant -> catalog.assistant?.name?.ifBlank { "未命名助手" }
        PetTargetMode.Session -> catalog.session?.title?.ifBlank { "未命名会话" }
        null -> null
    }
}

internal enum class PetTargetMode(val label: String) { Assistant("助手"), Session("会话") }

internal class PetConfigViewModel(
    private val configuration: PetConfiguration,
    private val preferences: PetSettingsRepository,
    voiceProfiles: VoiceProfilesRepository,
) : ViewModel() {
    private val error = MutableStateFlow<String?>(null)
    private val ttsProfiles = voiceProfiles.profiles.map { entries -> entries.filter { it.kind == VoiceKind.TTS && it.ready } }
    val state = combine(configuration.catalog, ttsProfiles, error, ::PetConfigUiState)
        .stateIn(viewModelScope, SharingStarted.Eagerly, PetConfigUiState())

    fun bind(assistantId: String, sessionId: String?) = save {
        val catalog = state.value.catalog
        require(catalog.assistants.any { it.id == assistantId }) { "助手已不可用" }
        require(sessionId == null || catalog.sessions.any { it.id == sessionId && it.assistantId == assistantId }) {
            "会话已不可用"
        }
        preferences.bind(PetBinding(assistantId, sessionId))
    }

    fun resolution(value: PetRenderResolution) = save { preferences.setResolution(value) }

    fun showInApp(enabled: Boolean) = save { preferences.setShowInApp(enabled) }

    fun showOutsideApp(enabled: Boolean) = save { preferences.setShowOutsideApp(enabled) }

    fun bindTts(profileId: String?) = save { preferences.bindTts(profileId) }

    fun autoSpeak(enabled: Boolean) = save { preferences.setAutoSpeak(enabled) }

    private fun save(action: suspend () -> Unit) {
        error.value = null
        configuration.scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w("Pets", "无法保存桌宠配置", e)
                error.value = e.message ?: "无法保存桌宠配置"
            }
        }
    }
}
