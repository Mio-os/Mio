package com.mine.minechat.core.model

/** PCM 有符号 16 位小端，按帧交付。 */
data class Pcm16Format(val sampleRate: Int, val channelCount: Int) {
    val frameBytes: Int get() = channelCount * 2
}
