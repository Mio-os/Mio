package com.mine.minechat.feature.logcat

/** 录制阶段：未开始 → 录制中 → 已停止（可导出 / 可清理 / 可重录）。 */
enum class LogcatPhase { Idle, Recording, Stopped }

/**
 * LogCat 页状态。
 * [lines] 界面缓冲（末尾若干行，单行已截断）；[lineCount] 本轮**累计**已写盘行数（含已被裁掉的，
 * 故它大于 [lines].size 时表示更早的行已被丢弃）；[exportFileName] SAF 导出的默认文件名（按开始录制时刻生成）。
 *
 * 界面与磁盘同为末尾 `LogcatRecorder.MaxLines` 行（性能债务 #8），所以 [lines] 就是导出文件的内容。
 */
data class LogcatUiState(
    val phase: LogcatPhase = LogcatPhase.Idle,
    val lines: List<String> = emptyList(),
    val lineCount: Long = 0L,
    val exportFileName: String? = null,
)