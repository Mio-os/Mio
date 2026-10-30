package com.mine.minechat.core.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * WAV 封装单测（[AudioRecorder.wrapWav]，纯字节逻辑，不碰 Android 运行时）。
 *
 * 为什么值得单独测：WAV 头写错的失败形态是**静默的**——
 * 采样率字段写错 ⇒ 服务端按头解码，语音变调（快放/慢放）但**不报错**，
 * 识别结果是一堆错字，排查时根本不会想到是头写错了。
 */
class WavWrapTest {

    private fun bytes(wav: ByteArray, from: Int, len: Int) = wav.copyOfRange(from, from + len)

    private fun ascii(wav: ByteArray, from: Int, len: Int) = String(bytes(wav, from, len), Charsets.US_ASCII)

    private fun intLE(wav: ByteArray, at: Int): Int =
        (wav[at].toInt() and 0xFF) or
            ((wav[at + 1].toInt() and 0xFF) shl 8) or
            ((wav[at + 2].toInt() and 0xFF) shl 16) or
            ((wav[at + 3].toInt() and 0xFF) shl 24)

    private fun shortLE(wav: ByteArray, at: Int): Int =
        (wav[at].toInt() and 0xFF) or ((wav[at + 1].toInt() and 0xFF) shl 8)

    @Test
    fun `总长度 = 44 字节头 + 数据`() {
        val pcm = ByteArray(1000)
        assertEquals(44 + 1000, AudioRecorder.wrapWav(pcm).size)
    }

    @Test
    fun `RIFF WAVE fmt data 四个标记各就各位`() {
        val wav = AudioRecorder.wrapWav(ByteArray(10))
        assertEquals("RIFF", ascii(wav, 0, 4))
        assertEquals("WAVE", ascii(wav, 8, 4))
        assertEquals("fmt ", ascii(wav, 12, 4))
        assertEquals("data", ascii(wav, 36, 4))
    }

    @Test
    fun `采样率写的是 16000，且与采集常量同源`() {
        // 这条是核心：写错采样率 ⇒ 服务端按错速解码 ⇒ 变调但不报错
        val wav = AudioRecorder.wrapWav(ByteArray(10))
        assertEquals(16_000, intLE(wav, 24))
        assertEquals(AudioRecorder.SampleRate, intLE(wav, 24))
    }

    @Test
    fun `声道数与位深正确`() {
        val wav = AudioRecorder.wrapWav(ByteArray(10))
        assertEquals(1, shortLE(wav, 22), "必须单声道：云端 ASR 只吃单声道")
        assertEquals(16, shortLE(wav, 34), "必须 16bit")
    }

    @Test
    fun `字节率与块对齐由采样率与位深推出`() {
        val wav = AudioRecorder.wrapWav(ByteArray(10))
        // byteRate = 16000 × 2（16bit 单声道）
        assertEquals(32_000, intLE(wav, 28))
        // blockAlign = 声道数 × 位深/8 = 2
        assertEquals(2, shortLE(wav, 32))
    }

    @Test
    fun `两个长度字段互相自洽`() {
        val pcm = ByteArray(500)
        val wav = AudioRecorder.wrapWav(pcm)
        // RIFF chunkSize = 36 + dataSize
        assertEquals(36 + 500, intLE(wav, 4))
        // data chunkSize = 实际数据长度
        assertEquals(500, intLE(wav, 40))
    }

    @Test
    fun `PCM 数据原样搬到第 44 字节之后`() {
        val pcm = ByteArray(8) { (it + 1).toByte() }
        val wav = AudioRecorder.wrapWav(pcm)
        assertTrue(bytes(wav, 44, 8).contentEquals(pcm)) { "数据被改动会导致噪声/识别失败" }
    }

    @Test
    fun `空 PCM 也产出合法头（不崩）`() {
        // 正常路径不会传空（stop() 会先判空），但头逻辑不该依赖数据非空
        val wav = AudioRecorder.wrapWav(ByteArray(0))
        assertEquals(44, wav.size)
        assertEquals("RIFF", ascii(wav, 0, 4))
        assertEquals(0, intLE(wav, 40))
    }
}
