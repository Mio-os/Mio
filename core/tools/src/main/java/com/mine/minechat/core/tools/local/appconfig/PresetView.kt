package com.mine.minechat.core.tools.local.appconfig

import com.mine.minechat.core.model.BUILTIN_PRESET_IDS
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.core.model.TavernPreset

// 预设渲染：结构摘要（头 + 条目索引）+ 按需单条正文。长正文默认不返回，避免出口 24K 截断。
internal fun renderPreset(p: TavernPreset, contentOf: String?): String = buildString {
    appendLine("预设 ${p.id}｜${p.name}｜${p.entries.size} 条" + if (p.id in BUILTIN_PRESET_IDS) "｜内置(不可删)" else "")
    val mp: PresetModelParams = p.modelParams
    appendLine("采样：temperature=${mp.temperature ?: "-"} top_p=${mp.topP ?: "-"} top_k=${mp.topK ?: "-"} max_tokens=${mp.maxTokens ?: "-"} squash=${mp.squashSystemMessages ?: "-"}")
    appendLine("条目：")
    p.entries.forEach { e ->
        appendLine(
            "· [${e.entryIndex}] ${e.identifier}｜${e.name}｜role=${e.role}｜enabled=${e.enabled}" +
                "｜marker=${e.marker}｜mounted=${e.mounted}｜正文 ${e.content.length} 字",
        )
    }
    if (contentOf != null) {
        val e = p.entries.firstOrNull { it.identifier == contentOf }
        appendLine(
            if (e == null) "（未找到条目 $contentOf）"
            else "\n—— 条目 ${e.identifier} 正文 ——\n${e.content.ifBlank { "（空）" }}",
        )
    }
}