package com.mine.mio.feature.pets.config

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.PetSettingsRepository
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.model.PetBinding
import com.mine.mio.core.model.PetSize
import com.mine.mio.core.model.VoiceKind
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.pets.PetConfiguration
import com.mine.mio.feature.pets.PetsCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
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
    private val ttsProfiles = voiceProfiles.profiles
        .map { entries -> entries.filter { it.kind == VoiceKind.TTS && it.ready } }
        .catch { e ->
            MineLog.w("Pets", "无法订阅桌宠语音配置列表", e)
            emit(emptyList())
        }
        .onStart { emit(emptyList()) }
    val state = combine(configuration.catalog, ttsProfiles, error, ::PetConfigUiState)
        .catch { e ->
            MineLog.w("Pets", "桌宠配置页状态流异常", e)
            emit(PetConfigUiState(error = e.message ?: "加载桌宠配置失败"))
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PetConfigUiState())

    fun bind(assistantId: String, sessionId: String?) = save {
        val catalog = state.value.catalog
        require(catalog.assistants.any { it.id == assistantId }) { "助手已不可用" }
        require(sessionId == null || catalog.sessions.any { it.id == sessionId && it.assistantId == assistantId }) {
            "会话已不可用"
        }
        preferences.bind(PetBinding(assistantId, sessionId))
    }

    fun size(value: PetSize) = save { preferences.setSize(value) }

    fun sizePercent(percent: Int) = save { preferences.setSizePercent(percent) }

    fun autoRoam(enabled: Boolean) = save { preferences.setAutoRoam(enabled) }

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
