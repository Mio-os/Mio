package com.mine.minechat.feature.chat.voice

import com.mine.minechat.core.audio.VoiceInputController
import com.mine.minechat.core.audio.VoiceInputPhase

import com.mine.minechat.core.audio.AudioSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// 语音输入状态机录音起停时序的单测；配置解析与异常路径见 VoiceInputConfigTest。
class VoiceInputControllerTest {

    @Test
    fun `按下开始录音，状态进 Recording`() = runTest {
        val audio = FakeAudio()
        val c = VoiceInputController(audio, FakeTranscriber(), FakeProfiles(listOf(asrProfile())), this)
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()

        assertEquals(1, audio.started)
        assertEquals(VoiceInputPhase.Recording, c.state.value.phase)
    }

    @Test
    fun `重复按下不会开第二条录音流`() = runTest {
        val audio = FakeAudio()
        val c = VoiceInputController(audio, FakeTranscriber(), FakeProfiles(listOf(asrProfile())), this)
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        c.onLongPressStart() // 手势层重复触发
        testScheduler.advanceUntilIdle()

        assertEquals(1, audio.started, "两条流会抢同一麦克风")
    }

    @Test
    fun `松手停止录音并回填识别结果`() = runTest {
        val audio = FakeAudio()
        val transcriber = FakeTranscriber(text = "今天天气不错")
        val c = VoiceInputController(audio, transcriber, FakeProfiles(listOf(asrProfile())), this)

        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        var got: String? = null
        c.onLongPressEnd { got = it }
        testScheduler.advanceUntilIdle()

        assertEquals(1, audio.stopped)
        assertEquals("今天天气不错", got)
        assertEquals(VoiceInputPhase.Idle, c.state.value.phase)
    }

    @Test
    fun `录音器还在启动时松手也会停止录音`() = runTest {
        val ready = CompletableDeferred<Unit>()
        val audio = FakeAudio(result = null)
        val recorder = object : AudioSource by audio {
            override suspend fun start(scope: CoroutineScope) {
                ready.await()
                audio.start(scope)
            }
        }
        val transcriber = FakeTranscriber()
        val c = VoiceInputController(recorder, transcriber, FakeProfiles(listOf(asrProfile())), this)

        c.onLongPressStart()
        testScheduler.runCurrent()
        c.onLongPressEnd { }
        ready.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals(1, audio.stopped)
        assertFalse(audio.isRecording)
        assertEquals(VoiceInputPhase.Idle, c.state.value.phase)
        assertEquals(0, transcriber.calls)
    }

    @Test
    fun `松手把 WAV 字节原样交给识别器`() = runTest {
        val audio = FakeAudio(result = ByteArray(44 + 160))
        val transcriber = FakeTranscriber()
        val c = VoiceInputController(audio, transcriber, FakeProfiles(listOf(asrProfile())), this)
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        c.onLongPressEnd { }
        testScheduler.advanceUntilIdle()

        assertEquals(204, transcriber.lastAudioSize)
    }

    @Test
    fun `没在录时松手不发请求`() = runTest {
        val audio = FakeAudio()
        val transcriber = FakeTranscriber()
        val c = VoiceInputController(audio, transcriber, FakeProfiles(listOf(asrProfile())), this)
        c.onLongPressEnd { }
        testScheduler.advanceUntilIdle()

        assertEquals(0, audio.stopped, "空闲时松手不该去停一个不存在的录音")
        assertEquals(0, transcriber.calls)
        assertEquals(VoiceInputPhase.Idle, c.state.value.phase)
    }

    @Test
    fun `取消会丢弃录音且不进识别`() = runTest {
        val audio = FakeAudio()
        val transcriber = FakeTranscriber()
        val c = VoiceInputController(audio, transcriber, FakeProfiles(listOf(asrProfile())), this)
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        c.cancel()
        testScheduler.advanceUntilIdle()

        assertEquals(1, audio.cancelled)
        assertEquals(VoiceInputPhase.Idle, c.state.value.phase)
        assertEquals(0, transcriber.calls)
    }

    @Test
    fun `关闭时仍在初始化的麦克风会在初始化完成后释放`() = runTest {
        val ready = CompletableDeferred<Unit>()
        val audio = FakeAudio()
        val recorder = object : AudioSource by audio {
            override suspend fun start(scope: CoroutineScope) {
                ready.await()
                audio.start(scope)
            }
        }
        val controller = VoiceInputController(recorder, FakeTranscriber(), FakeProfiles(listOf(asrProfile())), this)

        controller.onLongPressStart()
        testScheduler.runCurrent()
        controller.cancel()
        ready.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals(1, audio.cancelled)
        assertFalse(audio.isRecording)
        assertEquals(VoiceInputPhase.Idle, controller.state.value.phase)
    }

    @Test
    fun `取消转写后迟到的结果不会写入下一个会话`() = runTest {
        val reply = CompletableDeferred<String>()
        val audio = FakeAudio()
        val controller = VoiceInputController(
            audio, { _, _, _, _ -> withContext(NonCancellable) { reply.await() } },
            FakeProfiles(listOf(asrProfile())), this,
        )
        var delivered: String? = null

        controller.onLongPressStart()
        testScheduler.runCurrent()
        controller.onLongPressEnd { delivered = it }
        testScheduler.runCurrent()
        assertEquals(VoiceInputPhase.Transcribing, controller.state.value.phase)
        controller.cancel()
        reply.complete("旧绑定")
        testScheduler.advanceUntilIdle()

        assertNull(delivered)
        assertEquals(VoiceInputPhase.Idle, controller.state.value.phase)
        assertEquals(1, audio.cancelled)
    }

    @Test
    fun `语种提示透传给识别器`() = runTest {
        val transcriber = FakeTranscriber()
        val c = VoiceInputController(
            FakeAudio(), transcriber, FakeProfiles(listOf(asrProfile())), this,
            language = "zh",
        )
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        c.onLongPressEnd { }
        testScheduler.advanceUntilIdle()

        assertEquals("zh", transcriber.lastLanguage)
    }

    @Test
    fun `空闲态不 busy 也不 recording`() = runTest {
        val c = VoiceInputController(FakeAudio(), FakeTranscriber(), FakeProfiles(emptyList()), this)
        assertFalse(c.state.value.isBusy)
        assertFalse(c.state.value.isRecording)
    }
}
