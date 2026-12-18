package com.mine.mio.feature.chat.message

// 重试态文案（转圈旁/悬浮胶囊常显）：次数 + 人话原因——用户至少能判断「在等什么、值不值得等」。
// 只放纯拼装，颜色/排版归调用方；delayMs 有意不上屏（静置期间会立刻变成谎话）。
internal fun retryLabel(attempt: Int, maxAttempts: Int, reason: String): String =
    "正在重试 $attempt/$maxAttempts · $reason"

// 前台触顶上下文压缩阻塞态文案判定（MessageList 与 LiveExecutionPill 唯一真源）。
internal fun compactingStatusOf(activityLabel: String?): String? =
    activityLabel?.takeIf { it.contains("压缩") }