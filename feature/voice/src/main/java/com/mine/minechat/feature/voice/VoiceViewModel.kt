package com.mine.minechat.feature.voice

import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.VoiceSettingsRepository
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 语音服务页 ViewModel：三流汇合 → [VoiceUiState]。
 *
 * 三条来源：
 * - [VoiceSettingsRepository.settings]：真实配置（DataStore `voice_settings`）；
 * - [ProviderRepository.providers]：提供商候选（端点与密钥的唯一来源）；
 * - [ModelRepository.models]：模型候选（**仅作加速选择**，页面同时允许手填）。
 *
 * ## 写口一律「只写这一键」
 *
 * 每个 `on*` 只调对应的单个 setter，不做「改 A 顺手改 B」——任何跨键联动都是
 * 将来「改了没生效」类缺陷的温床。分段上限的夹取在存储层做（`setTtsMaxChars` 内部 coerce），
 * 故这里直接把用户输入透传。
 */
class VoiceViewModel(
    private val voiceSettingsRepo: VoiceSettingsRepository,
    providers: ProviderRepository,
    models: ModelRepository,
) : ViewModel() {

    val uiState: StateFlow<VoiceUiState> =
        combine(
            voiceSettingsRepo.settings,
            providers.providers,
            models.models,
        ) { settings, providerList, modelList ->
            VoiceUiState(settings = settings, providers = providerList, models = modelList)
        }.stateIn(
            scope = viewModelScope,
            // 页面退出即停（5s 宽限覆盖进出设置子页的往返，不必重订阅）
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = VoiceUiState(),
        )

    // ---- TTS ----

    fun onTtsProviderSelect(providerId: String) = write { voiceSettingsRepo.setTtsProvider(providerId) }

    fun onTtsModelChange(model: String) = write { voiceSettingsRepo.setTtsModel(model) }

    fun onTtsVoiceChange(voice: String) = write { voiceSettingsRepo.setTtsVoice(voice) }

    fun onTtsFormatSelect(format: String) = write { voiceSettingsRepo.setTtsFormat(format) }

    /**
     * 分段上限：存储层负责夹到合法区间，故这里直接透传。
     * 输入非数字时调用方应传当前值（不改），不要传 0——那会被夹成下限 200，
     * 表现为「清空输入框后自己跳成 200」，比不改更迷惑。
     */
    fun onTtsMaxCharsChange(raw: Int) = write { voiceSettingsRepo.setTtsMaxChars(raw) }

    // ---- ASR ----

    fun onAsrProviderSelect(providerId: String) = write { voiceSettingsRepo.setAsrProvider(providerId) }

    fun onAsrModelChange(model: String) = write { voiceSettingsRepo.setAsrModel(model) }

    private fun write(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}
