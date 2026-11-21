package com.mine.minechat.core.domain.prompt.worldbook

import com.mine.minechat.core.model.WorldInfoPosition

// 世界书布局：8 位分桶 + 同位拼接 + wi_format 包装，供 assembler 按位注入提示词。
// OUTLET(7) 不进提示词，content 按 uid 写进宏引擎 outlets。
object WorldBookLayout {

    // 按 position 分桶；8 个键恒在（含空桶）。
    fun splitByPosition(entries: List<WorldInfoEntry>): Map<WorldInfoPosition, List<WorldInfoEntry>> {
        val out = WorldInfoPosition.entries.associateWith { mutableListOf<WorldInfoEntry>() }
        for (e in entries) out.getValue(e.position).add(e)
        return out
    }

    // 同位条目拼接（BEFORE/AFTER 桶）：order 升序、同 order 为激活序逆序（ST unshift 语义）。
    // 空 content 跳过，'\n' 连接；merge 须保持 NATURAL，避免与构建期反转叠加。
    fun join(entries: List<WorldInfoEntry>): String =
        entries.filter { it.content.isNotBlank() }   // 空 content 跳过
            .sortedByDescending { it.order }          // sortFn 降序·稳定（ties = 激活序）
            .asReversed()                             // unshift 净效果 = 整体反转
            .joinToString("\n") { it.content }

    // wi_format 包装：value 空 → ''；wiFormat 空白 → 原样返回；否则替换全部 {0} 占位。
    fun formatWi(value: String, wiFormat: String): String {
        if (value.isEmpty()) return ""
        if (wiFormat.isBlank()) return value
        return wiFormat.replace("{0}", value)
    }
}
