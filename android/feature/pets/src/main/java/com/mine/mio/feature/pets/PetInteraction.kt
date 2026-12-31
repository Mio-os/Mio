package com.mine.mio.feature.pets

import com.mine.mio.core.audio.AudioRecorder
import com.mine.mio.core.audio.MediaPlayerSegmentPlayer
import com.mine.mio.core.audio.TtsPlaybackController
import com.mine.mio.core.audio.TtsPlaybackPhase
import com.mine.mio.core.audio.VoiceInputController
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.domain.session.AgentRunView
import com.mine.mio.core.domain.session.SendChatResult
import com.mine.mio.core.domain.voice.SpeechService
import com.mine.mio.core.model.PetBinding
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.pets.overlay.PetOverlayController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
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
    private val activeNodeId: StateFlow<String> = MutableStateFlow(com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID),
) {
    private var currentNodeId: String = activeNodeId.value
    private val scope = configuration.scope
    private val controls = MutableStateFlow(PetsControls())
    private val catalog = configuration.catalog
    private var recordingLimit: Job? = null
    private var deliverRecording: ((String) -> Unit)? = null
    private val autoReplies = ArrayDeque<PetReply>()
    private val recordedReplies = linkedSetOf<String>()
    private val processSessions = PetProcessSessions()
    private var automaticVoice: PetAutomaticVoice? = null
    private val voice = VoiceInputController(
        AudioRecorder(), { profile, audio, name, language -> speech.transcribe(profile, audio, name, language) },
        profiles, scope,
    )
    private val playback = TtsPlaybackController(
        profiles, speech, MediaPlayerSegmentPlayer(), scope, measureVolume = false,
    )

    private val _outcomes = MutableSharedFlow<PetOutcomeNotice>(extraBufferCapacity = 8)
    internal val outcomes = _outcomes.asSharedFlow()

    private val currentSession = combine(catalog, processSessions.sessions) { data, index ->
        data.binding?.let { it.sessionId ?: index[it.assistantId] }
    }.distinctUntilChanged()
    private val taskSnapshot = currentSession
        .flatMapLatest { id ->
            if (id == null) {
                flowOf(null to PetTasksSnapshot())
            } else {
                tasks.observe(id)
                    .catch { e ->
                        MineLog.w("Pets", "无法订阅桌宠任务流: sessionId=$id", e)
                        emit(PetTasksSnapshot())
                    }
                    .map { id to it }
            }
        }
    private val baseState = combine(catalog, controls, taskSnapshot) { data, input, (taskSession, results) ->
        val target = data.binding?.let(processSessions::sessionFor)
        PetsUiState(data, if (target == taskSession) results else PetTasksSnapshot(), input, taskSessionId = target)
    }
    internal val state = combine(baseState, voice.state) { base, recording ->
        base.copy(voice = recording)
    }.catch { e ->
        MineLog.w("Pets", "桌宠交互状态流合并异常", e)
        emit(PetsUiState())
    }.stateIn(scope, SharingStarted.WhileSubscribed(), PetsUiState())

    init {
        scope.launch {
            combine(voice.state, playback.state) { recording, _ -> recording }.collect { recording ->
                if (recording.error != null) {
                    recordingLimit?.cancel()
                    recordingLimit = null
                    deliverRecording = null
                }
                playNext()
            }
        }
        scope.launch {
            catalog.map { it.binding }.distinctUntilChanged().collect {
                cancelRecording()
            }
        }
        scope.launch {
            val settings = catalog.map { it.binding to it.settings.speech }.distinctUntilChanged()
            val safeProfiles = profiles.profiles
                .catch { e ->
                    MineLog.w("Pets", "无法订阅桌宠语音配置流", e)
                    emit(emptyList())
                }
                .onStart { emit(emptyList()) }
            combine(settings, safeProfiles) { (binding, speech), available ->
                binding?.let { target -> speech.automaticProfile(available)?.let { PetAutomaticVoice(target, it) } }
            }.distinctUntilChanged().catch { e ->
                MineLog.w("Pets", "桌宠自动朗读配置流异常", e)
            }.collect { target ->
                if (automaticVoice != null) resetPlayback()
                automaticVoice = target
            }
        }
        scope.launch {
            overlay.state.map { it.active }.distinctUntilChanged().collect { active ->
                if (!active) {
                    cancelRecording()
                    resetPlayback()
                }
            }
        }
        scope.launch {
            activeNodeId.collect { nextNodeId ->
                if (nextNodeId == currentNodeId) return@collect
                currentNodeId = nextNodeId
                cancelRecording()
                resetPlayback()
                recordedReplies.clear()
                processSessions.clear()
                controls.value = PetsControls()
            }
        }
    }

    internal fun onDraft(text: String) {
        val binding = catalog.value.binding ?: return
        controls.update { it.copy(drafts = it.drafts + (binding to text), error = null, submitted = null) }
    }

    internal fun onSend(onSent: () -> Unit = {}) {
        val binding = catalog.value.binding ?: return
        sendTask(binding, controls.value.drafts[binding].orEmpty(), consumeDraft = true, onSent = onSent)
    }

    internal fun sendVoice(draft: PetVoiceDraft, onSent: () -> Unit) {
        if (draft.binding != catalog.value.binding) {
            onError("绑定目标已更改，请重新录音")
            return
        }
        sendTask(draft.binding, draft.text, consumeDraft = false, onSent)
    }

    private fun sendTask(binding: PetBinding, text: String, consumeDraft: Boolean, onSent: () -> Unit) {
        val assistant = catalog.value.assistant ?: return
        if (controls.value.sending || voice.state.value.isBusy || recordingLimit?.isActive == true || text.isBlank()) return
        val nodeAtSend = activeNodeId.value
        controls.update { it.copy(sending = true, error = null, submitted = null) }
        scope.launch {
            try {
                val target = processSessions.resolve(binding, sessions::getById)
                if (activeNodeId.value != nodeAtSend) return@launch
                when (val sent = tasks.send(target, assistant, text)) {
                    is SendChatResult.Accepted -> {
                        if (activeNodeId.value == nodeAtSend) {
                            onAccepted(nodeAtSend, binding, text.takeIf { consumeDraft }, sent)
                            onSent()
                        }
                    }
                    is SendChatResult.Rejected -> if (activeNodeId.value == nodeAtSend) onError(sent.message)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (activeNodeId.value == nodeAtSend) showFailure("任务发送失败", e)
            } finally {
                controls.update { it.copy(sending = false) }
            }
        }
    }

    private fun onAccepted(nodeAtSend: String, binding: PetBinding, draft: String?, sent: SendChatResult.Accepted) {
        processSessions.accepted(binding, sent.sessionId)
        controls.update {
            it.copy(
                drafts = if (draft != null) afterPetSend(it.drafts, binding, draft) else it.drafts,
                submitted = PetSubmission(binding, sent.runId, sent.queued),
            )
        }
        scope.launch { onTerminal(nodeAtSend, sent.runId, binding, sent.sessionId) }
    }

    private suspend fun onTerminal(nodeAtSend: String, runId: String, binding: PetBinding, sessionId: String) {
        try {
            val run = tasks.await(runId) ?: return
            if (activeNodeId.value != nodeAtSend || !isCurrent(binding, sessionId)) return
            controls.update { it.copy(unread = binding) }
            if (run.state != AgentRunView.State.COMPLETED) {
                val reason = run.failureCode?.takeIf(String::isNotBlank)?.let(::petFailureLabel) ?: "任务未完成"
                _outcomes.tryEmit(PetOutcomeNotice(runId, success = false, summary = reason))
                return
            }
            val reply = run.resultMessageId?.let { tasks.reply(it) }
            if (activeNodeId.value != nodeAtSend || !isCurrent(binding, sessionId)) return
            val preview = reply?.text?.trim()?.replace(Regex("\\s+"), " ")?.take(MaxOutcomePreviewChars)
            _outcomes.tryEmit(PetOutcomeNotice(runId, success = true, summary = preview))

            val target = automaticVoice?.takeIf { it.binding == binding } ?: return
            if (reply == null || automaticVoice != target) return
            if (recordedReplies.add(reply.id)) {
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

    private fun isCurrent(binding: PetBinding, sessionId: String): Boolean =
        overlay.state.value.active && catalog.value.binding == binding &&
            processSessions.sessionFor(binding) == sessionId

    internal fun markTasksRead() = controls.update { it.copy(unread = null) }

    private fun playNext() {
        val target = automaticVoice?.takeIf { it.binding == catalog.value.binding } ?: return
        if (!overlay.state.value.active || voice.state.value.isBusy || recordingLimit?.isActive == true) return
        if (playback.state.value.phase != TtsPlaybackPhase.Idle) return
        val next = autoReplies.removeFirstOrNull() ?: return
        playback.play(next.id, next.text, target.profile)
    }

    internal fun startRecording(onResult: (PetVoiceDraft) -> Unit): Boolean {
        val binding = catalog.value.binding ?: return false
        if (!overlay.state.value.active || controls.value.sending || !voice.onLongPressStart()) return false
        controls.update { it.copy(error = null) }
        deliverRecording = { text ->
            if (overlay.state.value.active && catalog.value.binding == binding) {
                onResult(PetVoiceDraft(binding, text.trim()))
            }
        }
        recordingLimit = scope.launch {
            delay(MaxRecordingMillis)
            finishRecording()
        }
        playback.stop()
        return true
    }

    internal fun finishRecording() {
        val deliver = deliverRecording ?: return
        deliverRecording = null
        recordingLimit?.cancel()
        recordingLimit = null
        voice.onLongPressEnd(deliver)
    }

    internal fun cancelRecording() {
        recordingLimit?.cancel()
        recordingLimit = null
        deliverRecording = null
        voice.cancel()
        voice.clearError()
    }

    private fun resetPlayback() {
        autoReplies.clear()
        playback.stop()
    }

    internal fun onError(message: String) = controls.update { it.copy(error = message) }

    private fun showFailure(label: String, e: Exception) {
        MineLog.w("Pets", label, e)
        onError(e.message?.let { "$label · $it" } ?: label)
    }
}

private data class PetAutomaticVoice(val binding: PetBinding, val profile: VoiceProfile)

private const val MaxRecordingMillis = 60_000L
private const val MaxRememberedReplies = 64
private const val MaxOutcomePreviewChars = 48

internal fun afterPetSend(
    drafts: Map<PetBinding, String>, binding: PetBinding, sent: String,
): Map<PetBinding, String> = if (drafts[binding] == sent) drafts - binding else drafts
