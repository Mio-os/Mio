package com.mine.minechat.core.domain.voice

// 一次朗读任务的最小单元：已合成、可直接播放的音频片段，按 segmentIndex 顺序播放。
data class SpeechSegment(
    // 段序号（0 起）
    val segmentIndex: Int,
    // 该段原文（播放时高亮/调试对照用）
    val text: String,
    // 音频字节（格式见 VoiceSettings.ttsFormat）
    val audio: ByteArray,
) {
    // data class 带 ByteArray 必须手写 equals/hashCode，否则按引用比较
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpeechSegment) return false
        return segmentIndex == other.segmentIndex &&
            text == other.text &&
            audio.contentEquals(other.audio)
    }

    override fun hashCode(): Int {
        var result = segmentIndex
        result = 31 * result + text.hashCode()
        result = 31 * result + audio.contentHashCode()
        return result
    }
}

// 一次完整朗读的产物：segments 按段序升序；totalChars 仅作统计，不算时长。
data class SpeechResult(
    val segments: List<SpeechSegment>,
    val totalChars: Int,
) {
    val isEmpty: Boolean get() = segments.isEmpty()

    // 合并后的完整音频（仅在各段格式可拼接时使用，mp3 拼接可能有间隙）
    fun concatBytes(): ByteArray {
        val total = segments.sumOf { it.audio.size }
        val out = ByteArray(total)
        var offset = 0
        segments.forEach { seg ->
            seg.audio.copyInto(out, offset)
            offset += seg.audio.size
        }
        return out
    }
}

// 合成进度事件流（供「第 2/5 段」提示），事件流形式支持任意线程收集与取消。
sealed interface SpeechProgress {
    // 已切好 N 段，即将开始合成
    data class Segmented(val segmentCount: Int, val totalChars: Int) : SpeechProgress

    // 第 segmentIndex 段（0 起）合成完成，completed = 已完成段数
    data class SegmentReady(val segmentIndex: Int, val completed: Int, val total: Int) : SpeechProgress
}
