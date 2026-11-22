package com.mine.minechat.feature.pets

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.audio.AudioRecorder
import com.mine.minechat.core.audio.MediaPlayerSegmentPlayer
import com.mine.minechat.core.audio.TtsPlaybackController
import com.mine.minechat.core.audio.TtsPlaybackPhase
import com.mine.minechat.core.audio.VoiceInputController
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.PetSettingsRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.domain.session.AgentRunView
import com.mine.minechat.core.domain.session.SendChatResult
import com.mine.minechat.core.domain.voice.SpeechService
import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.pets.model.PetModelStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class PetsViewModel internal constructor(
    private val preferences: PetSettingsRepository,
    assistants: AssistantRepository,
    sessions: SessionRepository,
    private val tasks: PetTasks,
    profiles: VoiceProfilesRepository,
    speech: SpeechService,
    private val models: PetModelStore,
) : ViewModel() {
    private val controls = MutableStateFlow(PetsControls())
    private val catalog = combine(preferences.settings, assistants.assistants, sessions.observeMainSessions()) {
        settings, availableAssistants, availableSessions -> PetsCatalog(settings, availableAssistants, availableSessions, true)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PetsCatalog())
    private var pageVisible = false
    private var recordingLimit: Job? = null
    private val autoReplies = ArrayDeque<PetReply>()
    private val recordedReplies = linkedSetOf<String>()
    private val voice = VoiceInputController(
        AudioRecorder(), { profile, audio, name, language -> speech.transcribe(profile, audio, name, language) },
        profiles, viewModelScope,
    )
    private val playback = TtsPlaybackController(
        profiles, speech, MediaPlayerSegmentPlayer(), viewModelScope, measureVolume = true,
    )

    internal val volume: Float get() = playback.volume
    private val taskSnapshot = catalog.map { it.binding?.sessionId }.distinctUntilChanged()
        .flatMapLatest { id ->
            if (id == null) flowOf(null to PetTasksSnapshot())
            else tasks.observe(id).map { id to it }
        }
    private val model = catalog.map { it.settings.modelPath }.distinctUntilChanged().mapLatest(models::load)
    private val baseState = combine(catalog, controls, taskSnapshot, model) { data, input, (taskSession, results), pet ->
        PetsUiState(data, if (data.binding?.sessionId == taskSession) results else PetTasksSnapshot(), input, model = pet)
    }
    internal val state = combine(baseState, voice.state, playback.state) { base, recording, speaking ->
        base.copy(voice = recording, playback = speaking)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), PetsUiState())

    init {
        viewModelScope.launch {
            combine(voice.state, playback.state) { recording, _ -> recording }.collect { recording ->
                if (recording.error != null) {
                    recordingLimit?.cancel()
                    recordingLimit = null
                }
                playNext()
            }
        }
    }

    internal fun onPageVisible(visible: Boolean) {
        pageVisible = visible
        if (!visible) {
            onClosePanel()
            resetPlayback()
        }
    }

    internal fun onOpenPanel() = controls.update { it.copy(panelOpen = true, error = null) }

    internal fun onClosePanel() {
        cancelVoice()
        controls.update { it.copy(panelOpen = false) }
    }

    internal fun onDraft(text: String) {
        val binding = catalog.value.binding ?: return
        controls.update { it.copy(drafts = it.drafts + (binding to text), error = null) }
    }

    internal fun onBind(assistantId: String, sessionId: String?) {
        if (controls.value.sending || controls.value.binding) return
        cancelVoice()
        resetPlayback()
        controls.update { it.copy(binding = true, error = null) }
        viewModelScope.launch {
            try {
                val binding = PetBinding(assistantId, sessionId)
                preferences.bind(binding)
                catalog.first { it.settings.binding == binding }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showFailure("无法保存桌宠绑定", e)
            } finally {
                controls.update { it.copy(binding = false) }
            }
        }
    }

    internal fun onSend() {
        val binding = catalog.value.binding ?: return
        val assistant = catalog.value.assistant ?: return
        val input = controls.value
        val draft = input.drafts[binding].orEmpty()
        if (input.sending || input.binding || voice.state.value.isBusy || recordingLimit?.isActive == true ||
            draft.isBlank()
        ) return
        controls.update { it.copy(sending = true, error = null) }
        viewModelScope.launch {
            try {
                when (val sent = tasks.send(binding, assistant, draft)) {
                    is SendChatResult.Accepted -> onAccepted(binding, draft, sent)
                    is SendChatResult.Rejected -> onError(sent.message)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showFailure("任务发送失败", e)
            } finally {
                controls.update { it.copy(sending = false) }
            }
        }
    }

    private suspend fun onAccepted(binding: PetBinding, draft: String, sent: SendChatResult.Accepted) {
        val accepted = binding.copy(sessionId = sent.sessionId)
        controls.update { it.copy(drafts = afterPetSend(it.drafts, binding, accepted, draft)) }
        // 新会话在受理后变成同一个绑定的正式会话。
        if (binding.sessionId == null) {
            preferences.saveSessionIfPending(binding, sent.sessionId)
            catalog.first { it.settings.binding != binding }
        }
        viewModelScope.launch { onTerminal(sent.runId, accepted) }
    }

    private suspend fun onTerminal(runId: String, accepted: PetBinding) {
        try {
            val run = tasks.await(runId) ?: return
            if (run.state != AgentRunView.State.COMPLETED || !mayAutoSpeak(accepted)) return
            val reply = run.resultMessageId?.let { tasks.reply(it) } ?: return
            if (mayAutoSpeak(accepted) && recordedReplies.add(reply.id)) {
                if (recordedReplies.size > MaxRememberedReplies) recordedReplies.remove(recordedReplies.first())
                autoReplies.addLast(reply)
                playNext()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w("Pets", "无法读取任务结果", e)
        }
    }

    private fun mayAutoSpeak(binding: PetBinding): Boolean =
        pageVisible && !controls.value.binding && catalog.value.settings.autoSpeak && catalog.value.binding == binding

    private fun playNext() {
        if (!pageVisible || voice.state.value.isBusy || recordingLimit?.isActive == true) return
        if (playback.state.value.phase != TtsPlaybackPhase.Idle) return
        val next = autoReplies.removeFirstOrNull() ?: return
        playback.toggle(next.id, next.text)
    }

    internal fun onMicrophone() {
        if (!pageVisible || !controls.value.panelOpen || controls.value.sending || catalog.value.binding == null) return
        if (recordingLimit?.isActive == true) {
            finishRecording()
        } else if (!voice.state.value.isBusy) {
            recordingLimit = viewModelScope.launch {
                delay(MaxRecordingMillis)
                finishRecording()
            }
            playback.stop()
            if (!voice.onLongPressStart()) {
                recordingLimit?.cancel()
                recordingLimit = null
            }
        }
    }

    private fun finishRecording() {
        val binding = catalog.value.binding ?: return
        recordingLimit?.cancel()
        recordingLimit = null
        voice.onLongPressEnd { text ->
            if (pageVisible && controls.value.panelOpen && catalog.value.binding == binding) {
                controls.update {
                    val draft = appendPetTranscript(it.drafts[binding].orEmpty(), text)
                    it.copy(drafts = it.drafts + (binding to draft))
                }
            }
        }
    }

    private fun cancelVoice() {
        recordingLimit?.cancel()
        recordingLimit = null
        voice.cancel()
        voice.clearError()
    }

    internal fun onListen(reply: PetReply) {
        if (pageVisible && !voice.state.value.isBusy && recordingLimit?.isActive != true) {
            playback.toggle(reply.id, reply.text)
        }
    }

    internal fun onAutoSpeak(enabled: Boolean) {
        if (!enabled) autoReplies.clear()
        viewModelScope.launch {
            try {
                preferences.setAutoSpeak(enabled)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showFailure("无法保存自动播报设置", e)
            }
        }
    }

    private fun resetPlayback() {
        autoReplies.clear()
        playback.stop()
    }

    internal fun onImport(uri: Uri) {
        if (controls.value.importing) return
        controls.update { it.copy(importing = true, error = null) }
        viewModelScope.launch {
            try {
                val path = models.import(uri)
                preferences.selectModel(path)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showFailure("模型导入失败", e)
            } finally {
                controls.update { it.copy(importing = false) }
            }
        }
    }

    internal fun onError(message: String) = controls.update { it.copy(error = message) }

    private fun showFailure(label: String, e: Exception) {
        MineLog.w("Pets", label, e)
        onError(e.message?.let { "$label · $it" } ?: label)
    }

    override fun onCleared() {
        voice.release()
        resetPlayback()
        super.onCleared()
    }
}

private const val MaxRecordingMillis = 60_000L
private const val MaxRememberedReplies = 64

internal fun appendPetTranscript(draft: String, text: String): String {
    val separator = if (draft.isEmpty() || draft.endsWith('\n')) "" else "\n"
    return draft + separator + text.trim()
}

internal fun afterPetSend(
    drafts: Map<PetBinding, String>, old: PetBinding, accepted: PetBinding, sent: String,
): Map<PetBinding, String> {
    val remaining = drafts[old]
    val preserved = drafts - old
    return if (remaining.isNullOrBlank() || remaining == sent) preserved else preserved + (accepted to remaining)
}
