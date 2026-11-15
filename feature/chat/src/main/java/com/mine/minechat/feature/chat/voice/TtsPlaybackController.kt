package com.mine.minechat.feature.chat.voice

import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.staticCompositionLocalOf
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.domain.voice.SpeechService
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
// 选启用中且 ready 的 TTS 配置；播放层分段顺序播（先全合成完再播，配合转圈态）。
internal class TtsPlaybackController(
    private val profiles: VoiceProfilesRepository,
    private val speech: SpeechService,
    private val player: SegmentPlayer,
    private val scope: CoroutineScope,
) {

    private val _state = MutableStateFlow(TtsPlaybackState())
    val state: StateFlow<TtsPlaybackState> = _state.asStateFlow()

    private var job: Job? = null

    // 点「听」：三态分派（空闲起 / 合成中取消 / 播放中停止）。
    fun toggle(messageId: String, text: String) {
        val s = _state.value
        when {
            s.activeMessageId == messageId && s.phase != TtsPlaybackPhase.Idle -> stop()
            else -> start(messageId, text)
        }
    }

    // ⚠ 本协程只在两条路被取消：用户点「停止」与换条点听顶替（都经 [stop]）——取消是用户意图，不是失败。
    // 合成挂起点抛的是 CancellationException，它**必须先重抛**：runCatching 会连它一起吞，
    // 再被 fail() 写成一条报错 ⇒ 播放一切正常却弹出「… was cancelled」（release 包前缀是 R8 混淆后的类名，
    // 现场看到的就是「UF7 was cancelled」这类怪串）。
    private fun start(messageId: String, text: String) {
        stop()
        // Loading 同步置位（不等协程），保证「加载中再点取消」不被漏判成又一次 start。
        _state.value = TtsPlaybackState(phase = TtsPlaybackPhase.Loading, activeMessageId = messageId)
        job = scope.launch {
            val profile = try {
                resolveProfile()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: "读取语音配置失败")
                return@launch
            }
            if (profile == null) {
                fail("语音合成未就绪：请到「设置 › 功能配置 › 语音 › 语音合成」启用一条已填好必填项的配置")
                return@launch
            }
            val files = try {
                speech.synthesizeToFiles(profile, text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e.message ?: "语音合成失败")
                return@launch
            }
            if (files.isEmpty()) {
                fail("这条消息没有可朗读的文本")
                return@launch
            }
            _state.value = TtsPlaybackState(phase = TtsPlaybackPhase.Playing, activeMessageId = messageId)
            player.play(files) {
                // 播完自然收尾（用户没点停止的那条路）
                if (_state.value.activeMessageId == messageId) _state.value = TtsPlaybackState()
            }
        }
    }

    // 停止 / 取消：杀在途合成 + 停播放器，回空闲。
    fun stop() {
        job?.cancel()
        job = null
        player.stop()
        _state.value = TtsPlaybackState()
    }

    // 消费一次性错误文案。
    fun clearError() {
        if (_state.value.error != null) _state.value = _state.value.copy(error = null)
    }

    // 页面销毁释放播放器。
    fun release() = stop()

    private fun fail(message: String) {
        _state.value = TtsPlaybackState(error = message)
    }

    // 取启用中且可用的 TTS 配置（与语音输入选路同口径）。
    private suspend fun resolveProfile(): VoiceProfile? =
        profiles.profiles.first().firstOrNull { it.kind == VoiceKind.TTS && it.enabled && it.ready }
}

// 分段顺序播放器（接口为 JVM 可测收窄；生产实现 = MediaPlayerSegmentPlayer）。
internal interface SegmentPlayer {

    // 按序播完 [files]（各段 = 消息分段合成的音频文件）；全部播完回调 [onAllCompleted]。
    fun play(files: List<File>, onAllCompleted: () -> Unit)

    // 立即停止（段间推进一并掐断；已开始的 play 不再回调）。
    fun stop()
}

// 生产播放器：MediaPlayer 逐段播（一个段落一个实例，播完释放换下一段）；AudioFocus v1 不接。
internal class MediaPlayerSegmentPlayer : SegmentPlayer {

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var remaining: List<File> = emptyList()
    private var onAllCompleted: (() -> Unit)? = null

    override fun play(files: List<File>, onAllCompleted: () -> Unit) {
        main.post {
            stopInternal()
            remaining = files
            this.onAllCompleted = onAllCompleted
            playNext()
        }
    }

    override fun stop() {
        main.post { stopInternal() }
    }

    private fun stopInternal() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        remaining = emptyList()
        onAllCompleted = null
    }

    private fun playNext() {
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
            mp.setOnPreparedListener { it.start() }
            mp.setOnCompletionListener {
                it.release()
                if (player === mp) player = null
                playNext()
            }
            mp.setOnErrorListener { mp2, what, extra ->
                MineLog.w("TtsPlayback", "段播放失败 what=$what extra=$extra")
                mp2.release()
                if (player === mp2) player = null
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
}

// 消息朗读控制器盖整棵会话树（ChatScreen 一处 provide，MessageList 就地取用）。
internal val LocalTtsPlayback = staticCompositionLocalOf<TtsPlaybackController?> { null }
