package com.mine.mio.core.domain.lifecycle

// 运行时系统提醒信封格式化策略：收口 SessionContextDiff、TurnStopping 与工具附加提醒三处手拼的 <system-reminder> 标签。
fun interface RuntimeReminderFormatter {
    fun format(body: String, header: String?): String
}

object RuntimeReminderEnvelope {
    val DEFAULT_FORMATTER = RuntimeReminderFormatter { body, header ->
        buildString {
            append("<system-reminder>\n")
            if (!header.isNullOrBlank()) {
                append(header)
                append('\n')
            }
            append(body)
            append("\n</system-reminder>")
        }
    }

    @Volatile
    var formatter: RuntimeReminderFormatter = DEFAULT_FORMATTER

    fun wrap(body: String, header: String? = null): String = formatter.format(body, header)

    fun wrapParts(parts: List<String>, header: String? = null): String? {
        val cleaned = parts.map(String::trim).filter(String::isNotEmpty)
        if (cleaned.isEmpty()) return null
        return wrap(cleaned.joinToString("\n\n"), header)
    }
}
