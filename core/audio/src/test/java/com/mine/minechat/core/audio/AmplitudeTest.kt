package com.mine.minechat.core.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 响度换算纯函数契约：PCM RMS → dBFS → 0..1 归一化。
 *
 * 波形 UI 的观感完全由这两个函数的映射决定：
 * - 垫噪底不够 ⇒ 安静环境永远一丝死线（用户看不出在录）；
 * - 上限不钳 ⇒ 大声喊叫把波形顶出胶囊；
 * - 字节序搞反 ⇒ 静音段算出鬼幅值（波形乱跳）。
 */
class AmplitudeTest {

    /** 16bit 小端样本（低位在前）→ ByteArray。 */
    private fun pcm(vararg samples: Int) = ByteArray(samples.size * 2).also { out ->
        samples.forEachIndexed { i, s ->
            out[i * 2] = (s and 0xFF).toByte()
            out[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
    }

    @Test
    fun `纯静音（全零）落到噪底之下，波形归一化为 0`() {
        val amp = AudioRecorder.dbToAmplitude(AudioRecorder.pcmRmsDb(pcm(0, 0, 0, 0), 8))
        assertEquals(0f, amp)
    }

    @Test
    fun `空块按静音处理不除零`() {
        assertEquals(0f, AudioRecorder.dbToAmplitude(AudioRecorder.pcmRmsDb(ByteArray(0), 0)))
    }

    @Test
    fun `恒定幅值的 RMS 与手算一致`() {
        // 恒幅 1000：RMS = 1000 ⇒ dB = 20·log10(1000/32768) ≈ -30.3dB
        val db = AudioRecorder.pcmRmsDb(pcm(1000, -1000, 1000, -1000), 8)
        assertEquals(-30.3f, db, 0.1f)
    }

    @Test
    fun `满幅方波钳在 1 不顶出胶囊`() {
        val amp = AudioRecorder.dbToAmplitude(AudioRecorder.pcmRmsDb(pcm(32767, -32768, 32767, -32768), 8))
        assertEquals(1f, amp)
    }

    @Test
    fun `映射区间钉死：-50dB→0、-10dB→1、两端钳制`() {
        assertEquals(0f, AudioRecorder.dbToAmplitude(-50f))
        assertEquals(1f, AudioRecorder.dbToAmplitude(-10f))
        assertEquals(0.5f, AudioRecorder.dbToAmplitude(-30f), 0.001f)
        assertEquals(0f, AudioRecorder.dbToAmplitude(-90f))
        assertEquals(1f, AudioRecorder.dbToAmplitude(0f))
    }

    @Test
    fun `小端字节序：同幅值正负样本互换结果不变`() {
        val a = AudioRecorder.pcmRmsDb(pcm(1000, -1000), 4)
        val b = AudioRecorder.pcmRmsDb(pcm(-1000, 1000), 4)
        assertEquals(a, b, 1e-6f)
    }

    @Test
    fun `奇数长度只取整样本（末尾单字节不参与）`() {
        val even = AudioRecorder.pcmRmsDb(pcm(1000, 1000), 4)
        val odd = AudioRecorder.pcmRmsDb(pcm(1000, 1000, 0) + byteArrayOf(0x7F), 5)
        assertEquals(even, odd, 1e-6f, "末尾半截样本混进来会算出鬼幅值")
    }

    @Test
    fun `正常说话音量落在映射中段（观感抽检）`() {
        // 典型说话幅值 ~500-3000 ⇒ dB ≈ -36..-21 ⇒ 归一化 0.35~0.72
        val quiet = AudioRecorder.dbToAmplitude(AudioRecorder.pcmRmsDb(pcm(500, -500), 4))
        val loud = AudioRecorder.dbToAmplitude(AudioRecorder.pcmRmsDb(pcm(3000, -3000), 4))
        assertTrue(quiet in 0.25f..0.45f, "安静说话应可见但不满格：$quiet")
        assertTrue(loud in 0.6f..0.85f, "大声说话应明显但不顶满：$loud")
    }
}
