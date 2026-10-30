package com.mine.minechat.feature.voice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.VoiceProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 单条语音配置的**详情/配置页** VM。
 *
 * ## 编辑即落库，没有「保存」按钮
 *
 * 与提供商详情不同：那边是一次性保存（因为要跑连接测试、且有草稿/已存两态）。
 * 语音这里字段少、彼此独立，且用户常「进来填一个字段就走」——
 * 每改一次就落库最省心，也不会出现「填完忘了保存」。
 *
 * [savedName] 仍单独记：顶栏标题用它而非 [draft]，避免打字时标题每键都变（观感抖）。
 *
 * ## 找不到怎么办
 *
 * 传入的 id 不存在（已删 / 坏 id）⇒ [VoiceDetailUiState.notFound] = true，页面显示可读提示，
 * **不自动新建**（静默造一条空配置比报错更糟）。
 */
class VoiceDetailViewModel(
    private val repo: VoiceProfilesRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(VoiceDetailUiState())
    val uiState: StateFlow<VoiceDetailUiState> = _uiState.asStateFlow()

    private var loadedId: String = ""

    /** 载入指定配置（重复调同 id 幂等；换 id 重新载入）。 */
    fun load(profileId: String) {
        if (profileId == loadedId) return
        loadedId = profileId
        viewModelScope.launch {
            val found = repo.profiles.first().firstOrNull { it.id == profileId }
            _uiState.value = if (found == null) {
                VoiceDetailUiState(loaded = true, notFound = true)
            } else {
                VoiceDetailUiState(draft = found, savedName = found.name, loaded = true)
            }
        }
    }

    // ---- 字段写入（每个只动自己那一键，落库走整体回写）----

    fun onNameChange(name: String) = edit { it.copy(name = name) }

    fun onModelChange(model: String) = edit { it.copy(model = model) }

    fun onVoiceChange(voice: String) = edit { it.copy(voice = voice) }

    fun onBaseUrlChange(url: String) = edit { it.copy(baseUrl = url) }

    fun onApiKeyChange(key: String) = edit { it.copy(apiKey = key) }

    fun onPathChange(path: String) = edit { it.copy(path = path) }

    /**
     * 切换协议族。
     *
     * **同时清空 path 与 baseUrl**：两者都是「按协议 + 按方向」的默认值，
     * 换协议后旧值几乎必然不适用（比如从 OpenAI 的 `/audio/transcriptions` 换到
     * 小米的 `/chat/completions`）。留着旧值 = 发到错误端点，且用户看不出为什么 400。
     * 清空后 `effectivePath` / `effectiveBaseUrl` 自动回落到新协议的默认值。
     */
    fun onProtocolSelect(protocol: VoiceProtocol) = edit {
        it.copy(protocol = protocol, path = "", baseUrl = "")
    }

    fun onFormatSelect(format: String) = edit { it.copy(format = format) }

    /**
     * 分段上限：夹取在 [VoiceProfile.MIN_CHARS_PER_SEGMENT]..[MAX_CHARS_PER_SEGMENT]。
     *
     * 在写入点夹而不是信任调用方：这个值直接进分段器，0 会让它直接抛。
     */
    fun onMaxCharsChange(raw: Int) = edit {
        it.copy(
            maxCharsPerSegment = raw.coerceIn(
                VoiceProfile.MIN_CHARS_PER_SEGMENT,
                VoiceProfile.MAX_CHARS_PER_SEGMENT,
            ),
        )
    }

    /** 改一份草稿并立即落库（整体回写：取全表 → 换掉自己 → 存）。 */
    private fun edit(transform: (VoiceProfile) -> VoiceProfile) {
        val current = _uiState.value.draft
        if (current.id.isBlank()) return
        val next = transform(current)
        _uiState.value = _uiState.value.copy(draft = next)
        viewModelScope.launch {
            val all = repo.profiles.first()
            repo.save(all.map { if (it.id == next.id) next else it })
            // 名称已落库才更新顶栏标题（打字过程中标题不跟）
            _uiState.value = _uiState.value.copy(savedName = next.name)
        }
    }
}
