package com.mine.minechat.core.domain.voice

/**
 * 一次朗读任务的最小单元：一个已合成、可直接播放的音频片段。
 *
 * 长文被切成 N 段后产生 N 个片段，**按顺序**播放即是一句完整回复。
 * [segmentIndex] 从 0 起，调用方据此判断「是否还有下一段」与显示进度。
 */
data class SpeechSegment(
    /** 段序号（0 起） */
    val segmentIndex: Int,
    /** 该段原文（用于播放时高亮/调试对照；不参与播放） */
    val text: String,
    /** 音频字节（容器格式见 VoiceSettings.ttsFormat） */
    val audio: ByteArray,
) {
    // data class 带 ByteArray 必须手写 equals/hashCode，否则按引用比较——
    // 单测里「两段内容相同应相等」这类断言会假红。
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

/**
 * 一次完整朗读的产物。
 *
 * [segments] 按 [SpeechSegment.segmentIndex] 升序；[totalChars] = 原文总字符数
 * （调用方可用于统计/计费估算；与音频时长无线性关系，不要拿它算时长）。
 */
data class SpeechResult(
    val segments: List<SpeechSegment>,
    val totalChars: Int,
) {
    val isEmpty: Boolean get() = segments.isEmpty()

    /** 合并后的完整音频**仅在各段格式可拼接时有意义**（mp3 逐段拼接在多数播放器可播但有间隙）。 */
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

/**
 * 合成过程中的进度事件（供调用方做「正在准备第 2/5 段」这类提示）。
 *
 * 用事件流而不是回调：调用方可能在任何线程收集，且需要支持取消（collect 一停就停）。
 */
sealed interface SpeechProgress {
    /** 已切好 N 段，即将开始合成 */
    data class Segmented(val segmentCount: Int, val totalChars: Int) : SpeechProgress

    /** 第 [segmentIndex] 段（0 起）合成完成，[completed] = 已完成段数 */
    data class SegmentReady(val segmentIndex: Int, val completed: Int, val total: Int) : SpeechProgress
}
