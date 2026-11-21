package com.mine.minechat.feature.logcat

// 录制阶段：未开始 → 录制中 → 已停止
enum class LogcatPhase { Idle, Recording, Stopped }

// LogCat 页状态：界面缓冲行、本轮累计写盘行数、SAF 导出默认文件名
data class LogcatUiState(
    val phase: LogcatPhase = LogcatPhase.Idle,
    val lines: List<String> = emptyList(),
    val lineCount: Long = 0L,
    val exportFileName: String? = null,
)