package com.mine.minechat.feature.chat.voice

import com.mine.minechat.core.audio.TtsPlaybackController
import com.mine.minechat.core.audio.TtsPlaybackPhase
import com.mine.minechat.core.audio.SegmentPlayer

import com.mine.minechat.core.audio.PcmStreamPlayer
import com.mine.minechat.core.domain.repository.AsrRepository
import com.mine.minechat.core.domain.repository.TtsRepository
import com.mine.minechat.core.domain.repository.VoiceProfilesRepository
import com.mine.minechat.core.domain.voice.SpeechService
import com.mine.minechat.core.domain.voice.SpeechSoundCache
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.TtsPlaybackMode
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.core.model.VoiceProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

// TtsPlaybackController 朗读编排状态机单测：三态流转 + 失败回空闲 + 选路按启用（播放器/合成/缓存全假件）。
class TtsPlaybackControllerTest {

    private val dispatcher = StandardTestDispatcher()

    private fun ttsProfile(enabled: Boolean = true) = VoiceProfile(
        id = "t1",
        name = "合成",
        kind = VoiceKind.TTS,
        protocol = VoiceProtocol.OpenAICompat,
        baseUrl = "https://api.example.com/v1",
        model = "tts-1",
        enabled = enabled,
    )

    private class FakeProfiles(initial: List<VoiceProfile>) : VoiceProfilesRepository {
        val state = MutableStateFlow(initial)
        override val profiles: Flow<List<VoiceProfile>> = state
        override suspend fun save(profiles: List<VoiceProfile>) { state.value = profiles }
    }

    // 假 TTS 仓：返回固定字节，只记录入参；[holdMs] > 0 时合成挂起（供取消用例占住「合成中」窗口）。
    private class FakeTts(
        private val holdMs: Long = 0,
        private val pcm: (String) -> Flow<ByteArray> = { error("未选择流式") },
    ) : TtsRepository {
        var calls = 0
        override suspend fun synthesize(
            provider: Provider,
            modelName: String,
            voice: String,
            text: String,
            responseFormat: String,
            protocol: VoiceProtocol,
            instruction: String,
        ): ByteArray {
            calls++
            if (holdMs > 0) delay(holdMs)
            return byteArrayOf(1, 2, 3)
        }

        override fun streamPcm(
            provider: Provider, modelName: String, voice: String, text: String,
            protocol: VoiceProtocol, instruction: String,
        ): Flow<ByteArray> = pcm(text)
    }

    // 假缓存：write 记键，fileFor 对已写键给假文件。
    private class FakeCache : SpeechSoundCache {
        val written = mutableSetOf<String>()
        override suspend fun read(key: String): ByteArray? = null
        override suspend fun write(key: String, audio: ByteArray) { written += key }
        override suspend fun fileFor(key: String): File? =
            if (key in written) File("/tmp/fake/$key") else null
    }

    // 假播放器：记录播放/停止；播完回调由测试手动触发。
    private class FakePlayer : SegmentPlayer {
        var playing = false
        var stopCalls = 0
        var playedFiles = 0
        var onAllCompleted: (() -> Unit)? = null
        override fun play(files: List<File>, onAllCompleted: () -> Unit) {
            playing = true
            playedFiles = files.size
            this.onAllCompleted = onAllCompleted
        }
        override fun stop() {
            playing = false
            stopCalls++
            onAllCompleted = null
        }
    }

    // ASR 不参与朗读，占位实现永不调用。
    private object NoAsr : AsrRepository {
        override suspend fun transcribe(
            provider: Provider,
            modelName: String,
            audio: ByteArray,
            fileName: String,
            language: String,
            prompt: String,
            protocol: VoiceProtocol,
        ): String = error("朗读测试不碰 ASR")
    }

    private fun controller(
        profiles: FakeProfiles,
        cache: FakeCache = FakeCache(),
        player: FakePlayer = FakePlayer(),
        tts: FakeTts = FakeTts(),
        scope: TestScope,
        pcmPlayer: PcmStreamPlayer = PcmStreamPlayer { _, _, _, _ -> error("未选择流式") },
    ) = TtsPlaybackController(
        profiles = profiles,
        speech = SpeechService(tts = tts, asr = NoAsr, cache = cache),
        player = player,
        scope = scope,
        pcmPlayer = pcmPlayer,
    ) to player

    @Test
    fun `流式收到首块就播放且切换时取消旧消息`() = runTest(dispatcher) {
        val oldEnded = CompletableDeferred<Unit>()
        val holdOld = CompletableDeferred<Unit>()
        val holdTail = CompletableDeferred<Unit>()
        val profile = ttsProfile().copy(protocol = VoiceProtocol.MiMo, ttsPlaybackMode = TtsPlaybackMode.Streaming)
        val played = mutableListOf<Byte>()
        val (c, files) = controller(
            FakeProfiles(listOf(profile)), scope = this,
            tts = FakeTts(pcm = { text ->
                flow {
                    if (text == "旧") {
                        try {
                            emit(byteArrayOf(1, 0))
                            holdOld.await()
                        } finally {
                            oldEnded.complete(Unit)
                        }
                    } else {
                        check(oldEnded.isCompleted)
                        emit(byteArrayOf(2, 0))
                    }
                }
            }),
            pcmPlayer = PcmStreamPlayer { rate, channels, chunks, start ->
                assertEquals(24_000, rate)
                assertEquals(1, channels)
                chunks.collect { bytes -> played += bytes[0]; start() }
                holdTail.await()
            },
        )
        c.toggle("old", "旧")
        advanceUntilIdle()
        assertEquals(TtsPlaybackPhase.Playing, c.state.value.phase)
        assertEquals(listOf<Byte>(1), played)
        c.toggle("new", "新")
        advanceUntilIdle()
        assertEquals(listOf<Byte>(1, 2), played)
        assertEquals("new", c.state.value.activeMessageId)
        assertEquals(TtsPlaybackPhase.Playing, c.state.value.phase)
        assertEquals(0, files.playedFiles)
        holdTail.complete(Unit)
        advanceUntilIdle()
        assertEquals(TtsPlaybackPhase.Idle, c.state.value.phase)
        assertNull(c.state.value.error)
    }

    @Test
    fun `点听走完 加载中到播放中，播放器吃缓存文件`() = runTest(dispatcher) {
        val (c, player) = controller(FakeProfiles(listOf(ttsProfile())), scope = this)
        c.toggle("m1", "你好世界")
        advanceUntilIdle()

        assertEquals(TtsPlaybackPhase.Playing, c.state.value.phase)
        assertEquals("m1", c.state.value.activeMessageId)
        assertEquals(1, player.playedFiles, "播放器必须吃缓存文件列表（不进内存）")
        assertTrue(player.playing)
    }

    @Test
    fun `播完自然回空闲`() = runTest(dispatcher) {
        val (c, player) = controller(FakeProfiles(listOf(ttsProfile())), scope = this)
        c.toggle("m1", "hi")
        advanceUntilIdle()

        player.onAllCompleted?.invoke()
        assertEquals(TtsPlaybackPhase.Idle, c.state.value.phase)
        assertNull(c.state.value.activeMessageId)
    }

    @Test
    fun `播放中再点即停止`() = runTest(dispatcher) {
        val (c, player) = controller(FakeProfiles(listOf(ttsProfile())), scope = this)
        c.toggle("m1", "hi")
        advanceUntilIdle()

        c.toggle("m1", "hi")
        assertEquals(TtsPlaybackPhase.Idle, c.state.value.phase)
        assertEquals(false, player.playing, "再点必须把播放器停掉")
    }

    @Test
    fun `加载中再点即取消回空闲`() = runTest(dispatcher) {
        // 不推进 advanceUntilIdle：toggle 后立即再点 = Loading 态取消
        val (c, _) = controller(FakeProfiles(listOf(ttsProfile())), scope = this)
        c.toggle("m1", "hi")

        c.toggle("m1", "hi")
        advanceUntilIdle()
        assertEquals(TtsPlaybackPhase.Idle, c.state.value.phase, "转圈态点第二下必须能取消，否则用户被锁死")
    }

    @Test
    fun `合成中被停止 = 静默回空闲，不冒取消错误`() = runTest(dispatcher) {
        // holdMs 让合成挂起，占住「Loading 合成在飞」窗口 → 用户在飞期间按停止
        val (c, _) = controller(FakeProfiles(listOf(ttsProfile())), tts = FakeTts(holdMs = 1_000), scope = this)
        c.toggle("m1", "第一句")
        advanceTimeBy(200)
        c.stop()
        advanceUntilIdle()

        assertEquals(TtsPlaybackPhase.Idle, c.state.value.phase)
        // 取消是用户意图，不是失败：协程取消异常（"… was cancelled"）绝不许变成错误提示（旧码在此吐一条）
        assertNull(c.state.value.error, "停止是用户意图，不许弹「was cancelled」这类报错")
    }

    @Test
    fun `换条消息时旧合成被取消不打断新朗读`() = runTest(dispatcher) {
        val (c, _) = controller(FakeProfiles(listOf(ttsProfile())), tts = FakeTts(holdMs = 1_000), scope = this)
        c.toggle("m1", "第一句")
        advanceTimeBy(200)
        c.toggle("m2", "第二句")
        advanceUntilIdle()

        assertEquals(TtsPlaybackPhase.Playing, c.state.value.phase)
        assertEquals("m2", c.state.value.activeMessageId)
        assertNull(c.state.value.error, "旧句的取消收尾不许把新句踢回空闲，也不许冒错误")
    }

    @Test
    fun `没有启用中的 TTS 配置给指向语音页的文案且不停在转圈`() = runTest(dispatcher) {
        val (c, _) = controller(FakeProfiles(listOf(ttsProfile(enabled = false))), scope = this)
        c.toggle("m1", "hi")
        advanceUntilIdle()

        assertEquals(TtsPlaybackPhase.Idle, c.state.value.phase)
        assertTrue(c.state.value.error!!.contains("语音合成未就绪"))
        c.clearError()
        assertNull(c.state.value.error)
    }

    @Test
    fun `换一条消息点听 = 停旧的起新的`() = runTest(dispatcher) {
        val (c, _) = controller(FakeProfiles(listOf(ttsProfile())), scope = this)
        c.toggle("m1", "第一句")
        advanceUntilIdle()

        c.toggle("m2", "第二句")
        advanceUntilIdle()
        assertEquals(TtsPlaybackPhase.Playing, c.state.value.phase)
        assertEquals("m2", c.state.value.activeMessageId, "新消息的朗读必须顶替旧的")
    }

    @Test fun `显式绑定的 TTS 不依赖全局默认`() = runTest(dispatcher) {
        val (c, _) = controller(FakeProfiles(emptyList()), scope = this)
        c.play("m1", "测试回复", ttsProfile(enabled = false))
        advanceUntilIdle()
        assertEquals(TtsPlaybackPhase.Playing, c.state.value.phase)
    }

    @Test
    fun `错误文案消费后清空不重复弹`() = runTest(dispatcher) {
        val (c, _) = controller(FakeProfiles(emptyList()), scope = this)
        c.toggle("m1", "hi")
        advanceUntilIdle()
        assertTrue(c.state.value.error != null)

        c.clearError()
        assertNull(c.state.value.error)
        c.stop()
        assertNull(c.state.value.error)
    }
}
