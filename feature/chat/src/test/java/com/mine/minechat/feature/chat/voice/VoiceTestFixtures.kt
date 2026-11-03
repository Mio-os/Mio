package com.mine.minechat.feature.chat.voice

import com.mine.minechat.core.audio.AudioSource
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 语音输入测试的共用夹具（两个测试文件共享）。
 *
 * 抽出来是为了守 300 行硬门：单文件放不下「录音时序 + 配置解析 + 异常路径」三组用例，
 * 而夹具重复三份又会让改一处要改三处。
 */
internal class FakeAudio(
    private val result: ByteArray? = byteArrayOf(1, 2, 3),
    private val startError: String? = null,
    private val stopError: String? = null,
) : AudioSource {
    var started = 0
    var stopped = 0
    var cancelled = 0
    override var isRecording: Boolean = false
    override val amplitude: StateFlow<Float> = MutableStateFlow(0f)

    override suspend fun start(scope: CoroutineScope) {
        startError?.let { throw IllegalStateException(it) }
        started++
        isRecording = true
    }

    override suspend fun stop(): ByteArray? {
        stopError?.let { throw IllegalStateException(it) }
        stopped++
        isRecording = false
        return result
    }

    override suspend fun cancel() {
        cancelled++
        isRecording = false
    }
}

internal class FakeProfiles(private val list: List<VoiceProfile>) : VoiceProfilesRepository {
    override val profiles: Flow<List<VoiceProfile>> = MutableStateFlow(list)
    override suspend fun save(profiles: List<VoiceProfile>) = Unit
}

/** 假识别器：记录调用次数与最后一次入参，按脚本返回文本或抛错。 */
internal class FakeTranscriber(
    private val text: String = "你好世界",
    private val error: String? = null,
) : VoiceTranscriber {
    var calls = 0
    var lastAudioSize = -1
    var lastLanguage = ""
    var lastProfileId = ""

    override suspend fun transcribe(
        profile: VoiceProfile,
        audio: ByteArray,
        fileName: String,
        language: String,
    ): String {
        calls++
        lastProfileId = profile.id
        lastAudioSize = audio.size
        lastLanguage = language
        error?.let { throw IllegalStateException(it) }
        return text
    }
}

internal fun asrProfile(model: String = "whisper-1", enabled: Boolean = true) = VoiceProfile(
    id = "a1",
    name = "识别",
    kind = VoiceKind.ASR,
    model = model,
    enabled = enabled,
)