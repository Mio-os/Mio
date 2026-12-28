package com.mine.mio.core.audio

import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import com.mine.mio.core.domain.repository.VoiceProfilesRepository
import com.mine.mio.core.domain.voice.SpeechService
import com.mine.mio.core.model.VoiceKind
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

// 消息朗读状态：空闲 / 合成中 / 播放中。
enum class TtsPlaybackPhase { Idle, Loading, Playing }

// 消息朗读的页面级状态；[activeMessageId] = 正在加载/播放的消息，出错回 Idle。
data class TtsPlaybackState(
    val phase: TtsPlaybackPhase = TtsPlaybackPhase.Idle,
    val activeMessageId: String? = null,
    // 一次性错误文案（消费后调 clearError）。
    val error: String? = null,
)

// 消息朗读编排：三态分派（空闲起 / 合成中取消 / 播放中停止，换消息停旧起新）。
// 选启用且就绪的 TTS 配置，按该配置启动整段或 PCM 播放。
class TtsPlaybackController(
    private val profiles: VoiceProfilesRepository,
    private val speechProvider: () -> SpeechService,
    private val player: SegmentPlayer,
    private val scope: CoroutineScope,
    private val pcmPlayer: PcmStreamPlayer = AudioTrackPcmPlayer(),
    private val measureVolume: Boolean = false,
) {
    constructor(
        profiles: VoiceProfilesRepository,
        speech: SpeechService,
        player: SegmentPlayer,
        scope: CoroutineScope,
        pcmPlayer: PcmStreamPlayer = AudioTrackPcmPlayer(),
        measureVolume: Boolean = false,
    ) : this(
        profiles = profiles,
        speechProvider = { speech },
        player = player,
        scope = scope,
        pcmPlayer = pcmPlayer,
        measureVolume = measureVolume,
    )

    private val _state = MutableStateFlow(TtsPlaybackState())
    val state: StateFlow<TtsPlaybackState> = _state.asStateFlow()
    private val playbackVolume = PlaybackVolume()
    val volume: Float get() = if (_state.value.phase == TtsPlaybackPhase.Playing) playbackVolume.current() else 0f

    private var job: Job? = null
    private val playbackGate = Mutex()
    @Volatile private var sessionId = 0L

    // 点「听」：三态分派（空闲起 / 合成中取消 / 播放中停止）。
    fun toggle(messageId: String, text: String) {
        val s = _state.value
        when {
            s.activeMessageId == messageId && s.phase != TtsPlaybackPhase.Idle -> stop()
            else -> start(messageId, text)
        }
    }

    fun play(messageId: String, text: String, profile: VoiceProfile) = start(messageId, text, profile)

    private fun start(messageId: String, text: String, selectedProfile: VoiceProfile? = null) {
        stop()
        val session = sessionId
        _state.value = TtsPlaybackState(phase = TtsPlaybackPhase.Loading, activeMessageId = messageId)
        job = scope.launch {
            playbackGate.withLock {
                try {
                    val profile = selectedProfile ?: resolveProfile()
                        ?: error("语音合成未就绪：请到「设置 › 提供商 › TTS」启用一条已填好必填项的配置")
                    playMessage(session, messageId, text, profile)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (sessionId == session) fail(e.message ?: "语音合成失败")
                }
            }
        }
    }

    private suspend fun playMessage(session: Long, messageId: String, text: String, profile: VoiceProfile) {
        val volume: (Float) -> Unit = { if (sessionId == session) playbackVolume.publish(it) }
        val pcm = profile.streamingTtsFormat
        if (pcm != null) {
            check(text.isNotBlank()) { "这条消息没有可朗读的文本" }
            val started: () -> Unit = {
                scope.launch { markPlaying(session, messageId) }
            }
            val samples = speechProvider().streamPcm(profile, text)
            if (measureVolume) pcmPlayer.playWithVolume(pcm.sampleRate, pcm.channelCount, samples, started, volume)
            else pcmPlayer.play(pcm.sampleRate, pcm.channelCount, samples, started)
            complete(session)
        } else {
            val files = speechProvider().synthesizeToFiles(profile, text)
            check(files.isNotEmpty()) { "这条消息没有可朗读的文本" }
            markPlaying(session, messageId)
            if (measureVolume) player.playWithVolume(files, { complete(session) }, volume)
            else player.play(files) { complete(session) }
        }
    }

    private fun markPlaying(session: Long, messageId: String) {
        if (sessionId == session && _state.value.phase == TtsPlaybackPhase.Loading) {
            _state.value = TtsPlaybackState(phase = TtsPlaybackPhase.Playing, activeMessageId = messageId)
        }
    }

    private fun complete(session: Long) {
        if (sessionId == session) {
            playbackVolume.publish(0f)
            _state.value = TtsPlaybackState()
        }
    }

    // 停止 / 取消：杀在途合成 + 停播放器，回空闲。
    fun stop() {
        sessionId++
        job?.cancel()
        job = null
        player.stop()
        playbackVolume.publish(0f)
        _state.value = TtsPlaybackState()
    }

    // 消费一次性错误文案。
    fun clearError() {
        if (_state.value.error != null) _state.value = _state.value.copy(error = null)
    }

    // 页面销毁释放播放器。
    fun release() = stop()

    private fun fail(message: String) {
        playbackVolume.publish(0f)
        _state.value = TtsPlaybackState(error = message)
    }

    // 取启用中且可用的 TTS 配置（与语音输入选路同口径）。
    private suspend fun resolveProfile(): VoiceProfile? =
        profiles.profiles.first().firstOrNull { it.kind == VoiceKind.TTS && it.enabled && it.ready }
}

// 分段顺序播放器（接口为 JVM 可测收窄；生产实现 = MediaPlayerSegmentPlayer）。
interface SegmentPlayer {

    // 按序播完 [files]（各段 = 消息分段合成的音频文件）；全部播完回调 [onAllCompleted]。
    fun play(files: List<File>, onAllCompleted: () -> Unit)

    fun playWithVolume(files: List<File>, onAllCompleted: () -> Unit, onLevel: (Float) -> Unit) =
        play(files, onAllCompleted)

    // 立即停止（段间推进一并掐断；已开始的 play 不再回调）。
    fun stop()
}

// 生产播放器：MediaPlayer 逐段播（一个段落一个实例，播完释放换下一段）；AudioFocus v1 不接。
class MediaPlayerSegmentPlayer : SegmentPlayer {

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var remaining: List<File> = emptyList()
    private var onAllCompleted: (() -> Unit)? = null
    private var onLevel: ((Float) -> Unit)? = null
    private val meterScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var meterJob: Job? = null

    override fun play(files: List<File>, onAllCompleted: () -> Unit) = playFiles(files, onAllCompleted, null)

    override fun playWithVolume(files: List<File>, onAllCompleted: () -> Unit, onLevel: (Float) -> Unit) =
        playFiles(files, onAllCompleted, onLevel)

    private fun playFiles(files: List<File>, onAllCompleted: () -> Unit, onLevel: ((Float) -> Unit)?) {
        main.post {
            stopInternal()
            remaining = files
            this.onAllCompleted = onAllCompleted
            this.onLevel = onLevel
            playNext()
        }
    }

    override fun stop() {
        main.post { stopInternal() }
    }

    private fun stopInternal() {
        stopMeter()
        onLevel = null
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        remaining = emptyList()
        onAllCompleted = null
    }

    private fun playNext() {
        stopMeter()
        val next = remaining.firstOrNull()
        if (next == null) {
            onAllCompleted?.invoke()
            onAllCompleted = null
            return
        }
        remaining = remaining.drop(1)
        val mp = MediaPlayer()
        player = mp
        runCatching {
            mp.setDataSource(next.path)
            mp.setOnPreparedListener {
                if (player === it) {
                    it.start()
                    startMeter(it, next)
                }
            }
            mp.setOnCompletionListener {
                if (player !== it) return@setOnCompletionListener
                it.release()
                player = null
                playNext()
            }
            mp.setOnErrorListener { mp2, what, extra ->
                if (player !== mp2) return@setOnErrorListener true
                MineLog.w("TtsPlayback", "段播放失败 what=$what extra=$extra")
                mp2.release()
                player = null
                playNext() // 单段坏掉跳下一段，不停在半句
                true // 已处理：不让系统弹错误对话框
            }
            mp.prepareAsync()
        }.onFailure {
            MineLog.w("TtsPlayback", "段落无法打开：${next.path}")
            runCatching { mp.release() }
            if (player === mp) player = null
            playNext()
        }
    }

    private fun startMeter(media: MediaPlayer, file: File) {
        val publish = onLevel ?: return
        meterJob = meterScope.launch {
            val levels = try {
                filePlaybackLevels(file)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            while (player === media) {
                val pos = try {
                    media.currentPosition
                } catch (_: IllegalStateException) {
                    break
                }
                val bin = (pos / PlaybackLevelMillis).toInt().coerceAtLeast(0)
                publish(levels.getOrElse(bin) { 0f })
                delay(PlaybackLevelMillis)
            }
        }
    }

    private fun stopMeter() {
        meterJob?.cancel()
        meterJob = null
        onLevel?.invoke(0f)
    }
}
