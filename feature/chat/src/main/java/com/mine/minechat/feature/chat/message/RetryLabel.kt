package com.mine.minechat.feature.chat.message

// 重试态文案（转圈旁常显）：次数 + 人话原因——用户至少能判断「在等什么、值不值得等」。
// 只放纯拼装，颜色/排版归 GeneratingIndicator；delayMs 有意不上屏（静置期间会立刻变成谎话）。
internal fun retryLabel(attempt: Int, maxAttempts: Int, reason: String): String =
    "正在重试 $attempt/$maxAttempts · $reason"