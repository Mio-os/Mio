package com.mine.mio.feature.chat.composer

import com.mine.mio.core.domain.command.SlashCommand

// 斜杠命令执行后的统一浮层态（取代旧原生 M3 底部纯文本弹窗）。
internal sealed interface SlashCommandOverlayState {
    /** 无参 `/mode`：直接弹出与顶栏配置盒同源的权限三选一面板。 */
    data object ModePicker : SlashCommandOverlayState

    /** `/help`：按来源分组列出全部命令，点击条目直接触发。 */
    data class HelpList(val commands: List<SlashCommand>) : SlashCommandOverlayState

    /** `/skills`：列出全局与插件随包技能，点击条目直接执行。 */
    data class SkillList(val skills: List<SlashCommand>) : SlashCommandOverlayState

    /** `/status` 及其他多行回执：按结构化键值/条目排版展示并支持一键复制。 */
    data class StructuredReply(
        val commandName: String,
        val content: String,
    ) : SlashCommandOverlayState
}

internal sealed interface SlashReplyBlock {
    data class Heading(val text: String) : SlashReplyBlock
    data class KeyValue(val label: String, val value: String) : SlashReplyBlock
    data class Bullet(val text: String) : SlashReplyBlock
    data class Paragraph(val text: String) : SlashReplyBlock
}

// 将内置/插件命令返回的轻量 Markdown 文本整理成结构化展示块，剥离 `###`、`` ` ``、`**` 等原始噪点。
internal fun parseSlashReplyBlocks(content: String): List<SlashReplyBlock> {
    if (content.isBlank()) return emptyList()
    val blocks = mutableListOf<SlashReplyBlock>()
    content.lineSequence().forEach { rawLine ->
        val line = rawLine.trim()
        if (line.isEmpty()) return@forEach
        when {
            line.startsWith("#") -> {
                val heading = stripInlineMarkdown(line.trimStart('#').trim())
                if (heading.isNotEmpty()) blocks += SlashReplyBlock.Heading(heading)
            }
            line.startsWith("**") && line.endsWith("**") && line.length > 4 -> {
                val heading = stripInlineMarkdown(line.removeSurrounding("**").trim())
                if (heading.isNotEmpty()) blocks += SlashReplyBlock.Heading(heading)
            }
            line.startsWith("- ") || line.startsWith("• ") || line.startsWith("* ") -> {
                val body = stripInlineMarkdown(line.substring(2).trim())
                if (body.isEmpty()) return@forEach
                val kv = splitKeyValue(body)
                blocks += if (kv != null) {
                    SlashReplyBlock.KeyValue(kv.first, kv.second)
                } else {
                    SlashReplyBlock.Bullet(body)
                }
            }
            else -> {
                val clean = stripInlineMarkdown(line)
                if (clean.isNotEmpty()) blocks += SlashReplyBlock.Paragraph(clean)
            }
        }
    }
    return blocks
}

private fun splitKeyValue(text: String): Pair<String, String>? {
    val sepIndex = text.indexOf('：').takeIf { it > 0 } ?: return null
    val key = text.substring(0, sepIndex).trim()
    val value = text.substring(sepIndex + 1).trim()
    if (key.isEmpty() || value.isEmpty() || key.length > 16 || key.startsWith("/")) return null
    return key to value
}

private fun stripInlineMarkdown(text: String): String = text
    .replace("`", "")
    .replace("**", "")
    .trim()
