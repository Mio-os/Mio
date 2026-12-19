package com.mine.mio.feature.voice

import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.model.TtsPlaybackMode
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.mine.mio.core.domain.repository.GeminiVoice
import com.mine.mio.core.domain.repository.sameVoiceConnection

// 单条语音配置详情页 VM：草稿显式保存，id 不存在时置 notFound 而不自动新建。
class VoiceDetailViewModel(
    private val repo: VoiceProfilesRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(VoiceDetailUiState())
    val uiState: StateFlow<VoiceDetailUiState> = _uiState.asStateFlow()

    private val messages = Channel<AppSnackbarNotice>(Channel.BUFFERED)
    val events = messages.receiveAsFlow()

    private var loadedId: String = ""
    private var loadJob: Job? = null
    private var seeded = false
    private val writes = Mutex()

    suspend fun selectVoice(expected: VoiceProfile, voice: GeminiVoice): Boolean = writes.withLock {
        if (!_uiState.value.draft.sameVoiceConnection(expected)) return@withLock false
        if (!repo.selectVoice(expected, voice)) return@withLock false
        val latest = _uiState.value
        if (!latest.draft.sameVoiceConnection(expected)) return@withLock false
        _uiState.value = latest.copy(draft = latest.draft.copy(voice = voice.id, voiceDisplayName = voice.displayName))
        true
    }

    // 首帧兜底：列表页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // load() 到场以库真值接管（含老数据补默认值与落库）。
    fun seed(profile: VoiceProfile) {
        if (seeded || _uiState.value.loaded) return
        seeded = true
        val filled = profile.copy(
            baseUrl = profile.baseUrl.ifBlank { profile.protocol.defaultBaseUrl(profile.kind) },
            path = profile.path.ifBlank { profile.protocol.defaultPath(profile.kind) },
        )
        _uiState.value = VoiceDetailUiState(draft = filled, savedName = filled.name, loaded = true)
    }

    // 载入指定配置（同 id 幂等；切换 id 时取消上一轮在途加载）。
    fun load(profileId: String) {
        if (profileId == loadedId) return
        loadJob?.cancel()
        loadedId = profileId
        loadJob = viewModelScope.launch {
            val profiles = try {
                kotlinx.coroutines.withTimeoutOrNull(5_000L) { repo.profiles.first() }
            } catch (cancel: CancellationException) {
                if (loadedId == profileId) loadedId = ""
                throw cancel
            } catch (failure: Exception) {
                MineLog.w(TAG, "加载语音配置失败: $profileId", failure)
                if (loadedId == profileId) loadedId = ""
                val detail = failure.message?.trim().orEmpty()
                val text = if (detail.isEmpty()) "加载配置失败，请重试" else "加载配置失败：$detail"
                messages.trySend(AppSnackbarNotice(text, AppSnackbarType.Error))
                _uiState.update { state ->
                    if (state.draft.id.isBlank()) state.copy(loaded = true, loadError = text)
                    else state.copy(loaded = true)
                }
                return@launch
            }
            if (profiles == null) {
                if (loadedId == profileId) loadedId = ""
                MineLog.w(TAG, "加载语音配置超时: $profileId")
                val text = "加载配置超时，请重试"
                messages.trySend(AppSnackbarNotice(text, AppSnackbarType.Error))
                _uiState.update { state ->
                    if (state.draft.id.isBlank()) state.copy(loaded = true, loadError = text)
                    else state.copy(loaded = true)
                }
                return@launch
            }
            if (loadedId != profileId) return@launch
            val found = profiles.firstOrNull { it.id == profileId }
            if (found == null) {
                _uiState.value = VoiceDetailUiState(loaded = true, notFound = true, loadError = null)
                return@launch
            }
            // 老数据地址/路径留空的，一次性补成协议默认值
            val filled = found.copy(
                baseUrl = found.baseUrl.ifBlank { found.protocol.defaultBaseUrl(found.kind) },
                path = found.path.ifBlank { found.protocol.defaultPath(found.kind) },
            )
            _uiState.value = VoiceDetailUiState(draft = filled, savedName = filled.name, loaded = true, loadError = null)
            if (filled != found) {
                try {
                    writes.withLock {
                        val latest = repo.profiles.first()
                        repo.save(latest.map { if (it.id == filled.id) filled else it })
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    MineLog.w(TAG, "回写默认语音配置字段失败: ${filled.id}", failure)
                    val detail = failure.message?.trim().orEmpty()
                    val text = if (detail.isEmpty()) "保存默认配置失败，请重试" else "保存默认配置失败：$detail"
                    messages.trySend(AppSnackbarNotice(text, AppSnackbarType.Error))
                }
            }
        }
    }

    // ---- 字段写入 ----

    fun onNameChange(name: String) = edit { it.copy(name = name) }

    fun onModelChange(model: String) = edit { it.copy(model = model) }

    fun onVoiceChange(voice: String) = edit { it.copy(voice = voice, voiceDisplayName = "") }

    // 风格指令（MiMo 的 user message）；空串 = 不发 user 消息
    fun onInstructionChange(instruction: String) = edit { it.copy(instruction = instruction) }

    fun onBaseUrlChange(url: String) = edit { it.copy(baseUrl = url) }

    fun onApiKeyChange(key: String) = edit { it.copy(apiKey = key) }

    fun onPathChange(path: String) = edit { it.copy(path = path) }

    fun onFormatSelect(format: String) = edit { it.copy(format = format) }

    fun onPlaybackModeSelect(mode: TtsPlaybackMode) = edit { it.copy(ttsPlaybackMode = mode) }

    fun onEnabledChange(enabled: Boolean) = edit { it.copy(enabled = enabled) }

    // 分段上限不进 UI（固定用 VoiceProfile.DEFAULT_MAX_CHARS_PER_SEGMENT）：语音页只留「能用起来」的字段

    private fun edit(transform: (VoiceProfile) -> VoiceProfile) {
        _uiState.update { state -> state.copy(draft = transform(state.draft)) }
    }

    fun save() {
        val state = _uiState.value
        if (!state.loaded || state.notFound || !state.canSave || state.saving) return
        val draft = state.draft
        _uiState.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                writes.withLock {
                    val profiles = repo.profiles.first()
                    if (profiles.none { it.id == draft.id }) {
                        _uiState.update { it.copy(notFound = true) }
                        return@launch
                    }
                    repo.save(
                        profiles.map {
                            when {
                                it.id == draft.id -> draft
                                // 同方向互斥：启用当前配置时自动停用同方向（ASR 或 TTS）其他配置
                                draft.enabled && it.kind == draft.kind -> it.copy(enabled = false)
                                else -> it
                            }
                        },
                    )
                }
                _uiState.update { it.copy(savedName = draft.name) }
                messages.trySend(AppSnackbarNotice("已保存", AppSnackbarType.Success))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                MineLog.w(TAG, "保存语音配置失败: ${draft.id}", failure)
                val detail = failure.message?.trim().orEmpty()
                val notice = when {
                    detail.isEmpty() -> "保存失败，请重试"
                    detail.startsWith("保存失败") -> detail
                    else -> "保存失败：$detail"
                }
                messages.trySend(AppSnackbarNotice(notice, AppSnackbarType.Error))
            } finally {
                _uiState.update { it.copy(saving = false) }
            }
        }
    }

    private companion object {
        const val TAG = "VoiceDetailVM"
    }
}
