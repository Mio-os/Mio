package com.mine.minechat.feature.pets

import com.mine.minechat.core.audio.AudioRecorder
import com.mine.minechat.core.audio.MediaPlayerSegmentPlayer
import com.mine.minechat.core.audio.TtsPlaybackController
import com.mine.minechat.core.audio.TtsPlaybackPhase
import com.mine.minechat.core.audio.VoiceInputController
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.domain.session.AgentRunView
import com.mine.minechat.core.domain.session.SendChatResult
import com.mine.minechat.core.domain.voice.SpeechService
import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.pets.overlay.PetOverlayController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
internal class PetInteraction(
    configuration: PetConfiguration,
    private val sessions: SessionRepository,
    private val overlay: PetOverlayController,
    private val tasks: PetTasks,
    profiles: VoiceProfilesRepository,
    speech: SpeechService,
) {
    private val scope = configuration.scope
    private val controls = MutableStateFlow(PetsControls())
    private val catalog = configuration.catalog
    private val visibility = MutableStateFlow(false)
    val panelVisible = visibility.asStateFlow()
    private val pageVisible get() = visibility.value
    private var recordingLimit: Job? = null
    private val autoReplies = ArrayDeque<PetReply>()
    private val recordedReplies = linkedSetOf<String>()
    private val processSessions = PetProcessSessions()
    private var automaticPlayback = false
    private val voice = VoiceInputController(
        AudioRecorder(), { profile, audio, name, language -> speech.transcribe(profile, audio, name, language) },
        profiles, scope,
    )
    private val playback = TtsPlaybackController(
        profiles, speech, MediaPlayerSegmentPlayer(), scope, measureVolume = true,
    )

    internal val volume: Float get() = playback.volume
    private val currentSession = combine(catalog, processSessions.sessions) { data, index ->
        data.binding?.let { it.sessionId ?: index[it.assistantId] }
    }.distinctUntilChanged()
    private val taskSnapshot = currentSession
        .flatMapLatest { id ->
            if (id == null) flowOf(null to PetTasksSnapshot())
            else tasks.observe(id).map { id to it }
        }
    private val baseState = combine(catalog, controls, taskSnapshot) { data, input, (taskSession, results) ->
        val target = data.binding?.let(processSessions::sessionFor)
        PetsUiState(data, if (target == taskSession) results else PetTasksSnapshot(), input, taskSessionId = target)
    }
    internal val state = combine(baseState, voice.state, playback.state) { base, recording, speaking ->
        base.copy(voice = recording, playback = speaking)
    }.stateIn(scope, SharingStarted.WhileSubscribed(), PetsUiState())

    init {
        scope.launch {
            combine(voice.state, playback.state) { recording, _ -> recording }.collect { recording ->
                if (recording.error != null) {
                    recordingLimit?.cancel()
                    recordingLimit = null
                }
                playNext()
            }
        }
        scope.launch {
            catalog.map { it.binding }.distinctUntilChanged().collect {
                cancelVoice()
                resetPlayback()
            }
        }
        scope.launch {
            catalog.map { it.settings.autoSpeak }.distinctUntilChanged().collect { enabled ->
                if (!enabled) {
                    autoReplies.clear()
                    if (automaticPlayback) playback.stop()
                }
            }
        }
        scope.launch {
            overlay.state.map { it.active }.distinctUntilChanged().collect { active ->
                if (!active) resetPlayback()
            }
        }
    }

    internal fun onPageVisible(visible: Boolean) {
        if (pageVisible == visible) return
        visibility.value = visible
        if (!visible) {
            cancelVoice()
            if (!automaticPlayback) playback.stop()
        } else {
            controls.update { it.copy(error = null) }
        }
    }

    internal fun onDraft(text: String) {
        val binding = catalog.value.binding ?: return
        controls.update { it.copy(drafts = it.drafts + (binding to text), error = null) }
    }

    internal fun onSend() {
        val current = catalog.value
        val binding = current.binding ?: return
        val assistant = current.assistant ?: return
        val input = controls.value
        val draft = input.drafts[binding].orEmpty()
        if (input.sending || voice.state.value.isBusy || recordingLimit?.isActive == true ||
            draft.isBlank()
        ) return
        controls.update { it.copy(sending = true, error = null) }
        scope.launch {
            try {
                val target = processSessions.resolve(binding, sessions::getById)
                when (val sent = tasks.send(target, assistant, draft)) {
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

    private fun onAccepted(binding: PetBinding, draft: String, sent: SendChatResult.Accepted) {
        processSessions.accepted(binding, sent.sessionId)
        controls.update { it.copy(drafts = afterPetSend(it.drafts, binding, draft)) }
        scope.launch { onTerminal(sent.runId, binding, sent.sessionId) }
    }

    private suspend fun onTerminal(runId: String, binding: PetBinding, sessionId: String) {
        try {
            val run = tasks.await(runId) ?: return
            if (run.state != AgentRunView.State.COMPLETED || !mayAutoSpeak(binding, sessionId)) return
            val reply = run.resultMessageId?.let { tasks.reply(it) } ?: return
            if (mayAutoSpeak(binding, sessionId) && recordedReplies.add(reply.id)) {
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

    private fun mayAutoSpeak(binding: PetBinding, sessionId: String): Boolean =
        overlay.state.value.active && catalog.value.binding == binding && catalog.value.settings.autoSpeak &&
            processSessions.sessionFor(binding) == sessionId

    private fun playNext() {
        if (!overlay.state.value.active || !catalog.value.settings.autoSpeak ||
            voice.state.value.isBusy || recordingLimit?.isActive == true
        ) return
        if (playback.state.value.phase != TtsPlaybackPhase.Idle) return
        val next = autoReplies.removeFirstOrNull() ?: return
        automaticPlayback = true
        playback.toggle(next.id, next.text)
    }

    internal fun onMicrophone() {
        if (!pageVisible || controls.value.sending || catalog.value.binding == null) return
        if (recordingLimit?.isActive == true) {
            finishRecording()
        } else if (!voice.state.value.isBusy) {
            recordingLimit = scope.launch {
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
            if (pageVisible && catalog.value.binding == binding) {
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
            automaticPlayback = false
            playback.toggle(reply.id, reply.text)
        }
    }

    private fun resetPlayback() {
        autoReplies.clear()
        automaticPlayback = false
        playback.stop()
    }

    internal fun onError(message: String) = controls.update { it.copy(error = message) }

    private fun showFailure(label: String, e: Exception) {
        MineLog.w("Pets", label, e)
        onError(e.message?.let { "$label · $it" } ?: label)
    }

}

private const val MaxRecordingMillis = 60_000L
private const val MaxRememberedReplies = 64

internal fun appendPetTranscript(draft: String, text: String): String {
    val separator = if (draft.isEmpty() || draft.endsWith('\n')) "" else "\n"
    return draft + separator + text.trim()
}

internal fun afterPetSend(
    drafts: Map<PetBinding, String>, binding: PetBinding, sent: String,
): Map<PetBinding, String> {
    return if (drafts[binding] == sent) drafts - binding else drafts
}
