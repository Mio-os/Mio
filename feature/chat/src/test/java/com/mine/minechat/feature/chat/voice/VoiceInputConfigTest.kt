package com.mine.minechat.feature.chat.voice

import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 语音输入状态机：**配置解析与异常路径**。
 *
 * 重点钉三件：
 * 1. 太短的录音**不发请求**（空音频白花一次计费，且换回空识别）；
 * 2. 配置缺失 / 未填模型 / 方向不对 ⇒ 给**指向配置页**的可读文案，不是裸异常；
 * 3. 任何失败都必须回 [VoiceInputPhase.Idle]——卡在 Recording 会让下一次长按被吞掉。
 *
 * 录音起停时序见 [VoiceInputControllerTest]。
 */
class VoiceInputConfigTest {

    @Test
    fun `录音太短（stop 返回 null）给可读提示，不发请求`() = runTest {
        val transcriber = FakeTranscriber()
        val c = VoiceInputController(FakeAudio(result = null), transcriber, FakeProfiles(listOf(asrProfile())), this)
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        c.onLongPressEnd { }
        testScheduler.advanceUntilIdle()

        assertEquals("说话时间太短，没录到声音", c.state.value.error)
        assertEquals(0, transcriber.calls, "空音频不该发请求")
    }

    @Test
    fun `开始录音失败给出异常文案且停回 Idle`() = runTest {
        val c = VoiceInputController(
            FakeAudio(startError = "麦克风初始化失败"),
            FakeTranscriber(),
            FakeProfiles(listOf(asrProfile())),
            this,
        )
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()

        assertEquals("麦克风初始化失败", c.state.value.error)
        assertEquals(VoiceInputPhase.Idle, c.state.value.phase, "卡在 Recording 会让下次长按被吞")
    }

    @Test
    fun `停止录音抛错时给出文案`() = runTest {
        val c = VoiceInputController(
            FakeAudio(stopError = "停止录音失败"),
            FakeTranscriber(),
            FakeProfiles(listOf(asrProfile())),
            this,
        )
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        c.onLongPressEnd { }
        testScheduler.advanceUntilIdle()

        assertEquals("停止录音失败", c.state.value.error)
        assertEquals(VoiceInputPhase.Idle, c.state.value.phase)
    }

    @Test
    fun `识别失败时把异常文案交给提示条`() = runTest {
        val c = VoiceInputController(
            FakeAudio(),
            FakeTranscriber(error = "401 未授权"),
            FakeProfiles(listOf(asrProfile())),
            this,
        )
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        c.onLongPressEnd { }
        testScheduler.advanceUntilIdle()

        assertEquals("401 未授权", c.state.value.error)
        assertEquals(VoiceInputPhase.Idle, c.state.value.phase)
    }

    @Test
    fun `识别返回空串时提示没识别出文字`() = runTest {
        val c = VoiceInputController(
            FakeAudio(),
            FakeTranscriber(text = ""),
            FakeProfiles(listOf(asrProfile())),
            this,
        )
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        c.onLongPressEnd { }
        testScheduler.advanceUntilIdle()

        assertEquals("没有识别出文字", c.state.value.error)
    }

    @Test
    fun `没有 ASR 配置时提示去配置页，不发起识别`() = runTest {
        val transcriber = FakeTranscriber()
        val c = VoiceInputController(FakeAudio(), transcriber, FakeProfiles(emptyList()), this)
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        c.onLongPressEnd { }
        testScheduler.advanceUntilIdle()

        assertTrue(c.state.value.error!!.contains("语音识别未就绪")) { "文案应指向配置页" }
        assertEquals(0, transcriber.calls)
    }

    @Test
    fun `未启用的 ASR 配置不会被选中`() = runTest {
        // 用户令 2026-11-03：选路只认「启用中」，启用与否由用户在语音页三点里决定
        val transcriber = FakeTranscriber()
        val c = VoiceInputController(
            FakeAudio(),
            transcriber,
            FakeProfiles(listOf(asrProfile(enabled = false))),
            this,
        )
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        c.onLongPressEnd { }
        testScheduler.advanceUntilIdle()

        assertTrue(c.state.value.error!!.contains("语音识别未就绪"))
        assertEquals(0, transcriber.calls, "未启用的配置不该被拿去识别")
    }

    @Test
    fun `多条 ASR 只认启用中的那条`() = runTest {
        val enabledOther = asrProfile().copy(id = "a2", enabled = false)
        val transcriber = FakeTranscriber()
        val c = VoiceInputController(
            FakeAudio(),
            transcriber,
            FakeProfiles(listOf(enabledOther, asrProfile())),
            this,
        )
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        c.onLongPressEnd { }
        testScheduler.advanceUntilIdle()

        assertEquals("a1", transcriber.lastProfileId, "启用中的那条才是选路结果")
    }

    @Test
    fun `配置存在但没填模型时不当作可用`() = runTest {
        // ready=false 的配置发出去也是 400，不如提示去配置
        val transcriber = FakeTranscriber()
        val c = VoiceInputController(
            FakeAudio(),
            transcriber,
            FakeProfiles(listOf(asrProfile(model = ""))),
            this,
        )
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        c.onLongPressEnd { }
        testScheduler.advanceUntilIdle()

        assertTrue(c.state.value.error!!.contains("语音识别未就绪"))
        assertEquals(0, transcriber.calls)
    }

    @Test
    fun `只挑 ASR 方向，TTS 配置不会被拿去识别`() = runTest {
        val tts = VoiceProfile(id = "t1", name = "合成", kind = VoiceKind.TTS, model = "tts-1")
        val transcriber = FakeTranscriber()
        val c = VoiceInputController(FakeAudio(), transcriber, FakeProfiles(listOf(tts)), this)
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        c.onLongPressEnd { }
        testScheduler.advanceUntilIdle()

        assertTrue(c.state.value.error!!.contains("语音识别未就绪"))
        assertEquals(0, transcriber.calls, "拿 TTS 配置去识别会被方向校验拒掉")
    }

    @Test
    fun `错误文案消费后清空，不会重复弹`() = runTest {
        val c = VoiceInputController(
            FakeAudio(result = null),
            FakeTranscriber(),
            FakeProfiles(listOf(asrProfile())),
            this,
        )
        c.onLongPressStart()
        testScheduler.advanceUntilIdle()
        c.onLongPressEnd { }
        testScheduler.advanceUntilIdle()

        assertTrue(c.state.value.error != null)
        c.clearError()
        assertNull(c.state.value.error, "不清空会导致重组时重复弹同一条")
    }
}