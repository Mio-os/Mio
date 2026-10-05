package com.mine.minechat.feature.logcat

/** 导出文件种类：崩溃堆栈 / 抢救的会话录制日志 / 系统缓冲兜底转储。 */
enum class CrashExportKind { Stack, SessionLog, DumpLog }

/**
 * 崩溃兜底调试页状态。
 * [autoLogEnabled] 常开日志开关（SettingsRepository 落盘，开启后下次启动即自动录制）；
 * [reports] 崩溃留档列表（新→旧）；[latestStack] 最新一次崩溃的堆栈全文。
 */
data class CrashFallbackUiState(
    val autoLogEnabled: Boolean = false,
    val reports: List<CrashReport> = emptyList(),
    val latestStack: String? = null,
)
