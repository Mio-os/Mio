package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.TavernPreset
import java.util.UUID

// Only the effective preset can place a marker. Returned document text is expanded after macro evaluation.
internal class PresetTextSlot private constructor(
    val preset: TavernPreset,
    private val marker: String,
) {
    suspend fun expand(
        messages: List<PipelineMessage>,
        load: suspend () -> String,
    ): List<PipelineMessage> {
        if (messages.none { marker in it.content }) return messages
        val excerpt = load()
        return messages.filter { message ->
            if (marker !in message.content) return@filter true
            message.content = message.content.replace(marker, excerpt)
            message.content.isNotBlank()
        }
    }

    companion object {
        private fun pattern(macro: String) =
            Regex("""(?<!\\)\{\{\s*${Regex.escape(macro)}\s*\}\}""", RegexOption.IGNORE_CASE)

        fun place(preset: TavernPreset, macro: String): PresetTextSlot? {
            val name = pattern(macro)
            val placements = preset.entries.filter { it.enabled && it.mounted && !it.marker && name.containsMatchIn(it.content) }
            if (placements.isEmpty()) return null
            val marker = "MC_PRESET_SLOT_" + UUID.randomUUID().toString().replace("-", "")
            val entries = preset.entries.map { entry ->
                if (entry in placements) entry.copy(content = name.replace(entry.content, marker)) else entry
            }
            return PresetTextSlot(preset.copy(entries = entries), marker)
        }
    }
}
