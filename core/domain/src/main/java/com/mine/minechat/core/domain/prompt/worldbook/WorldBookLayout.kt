package com.mine.minechat.core.domain.prompt.worldbook

import com.mine.minechat.core.model.WorldInfoPosition

/**
 * 8 位分桶 + 同位拼接 + wi_format 包装
 * （对照 worldinfo.py split_by_position / join / format_wi，方案.md §4.3）。
 *
 * 消费方（阶段 F assembler 接线）：
 *  BEFORE(0)/AFTER(1) → join 后包 wi_format，拼进系统提示词锚点前/后；
 *  AN_TOP(2)/AN_BOTTOM(3)/EM_TOP(5)/EM_BOTTOM(6) → Author's Note / 示例消息位；
 *  AT_DEPTH(4) → [WorldBookDepthGrouper] 分组后按 depth 注入聊天历史；
 *  OUTLET(7) → 不进提示词：content 按 uid 写进宏引擎 outlets
 *  （assembler: `eng.outlets = {str(uid): content}`），供 {{getglobalvar=…}} 取用。
 */
object WorldBookLayout {

    /** 按 position 分桶；8 个键恒在（含空桶，对照 Python dict 预建键；桶序 = 枚举 0..7）。 */
    fun splitByPosition(entries: List<WorldInfoEntry>): Map<WorldInfoPosition, List<WorldInfoEntry>> {
        val out = WorldInfoPosition.entries.associateWith { mutableListOf<WorldInfoEntry>() }
        for (e in entries) out.getValue(e.position).add(e)
        return out
    }

    /**
     * 同位条目拼接（BEFORE/AFTER 桶）。对照 world-info.js BUILDING PROMPT（5082-5147）：
     * `[...allActivatedEntries.values()].sort(sortFn).forEach { WIBeforeEntries.unshift(content) }`，
     * `sortFn = (a, b) => b.order - a.order`（order 降序·稳定），unshift = 头插。
     * 净效果 = order 升序、**同 order 组内 = 激活顺序的逆序**（与 [WorldBookDepthGrouper] 同一机制）；
     * 空 content 跳过（'skipped adding to prompt due to empty content'），'\n' 连接。
     *
     * ⚠ ST 源码 > Python 参照：worldinfo.py 的 join 此前漏了 unshift 反转（只有 group_depth 复刻），
     * 致 BEFORE/AFTER 同 order 条目顺序与真实 ST 相反（实证 F:\ST\Test\out\st_req.txt 的 [2] 块）。
     * 反转修在构建期 join、merge 须保持 [MergeTieBreak.NATURAL]——否则 AT_DEPTH 会被
     * [WorldBookDepthGrouper] 二次反转（双重反转陷阱）。
     */
    fun join(entries: List<WorldInfoEntry>): String =
        entries.filter { it.content.isNotBlank() }   // 空 content 跳过
            .sortedByDescending { it.order }          // sortFn 降序·稳定（ties = 激活序）
            .asReversed()                             // unshift 净效果 = 整体反转
            .joinToString("\n") { it.content }

    /**
     * 对照 openai.js formatWorldInfo：value 为空 → ''；wiFormat 空白 → 原样返回；
     * 否则替换 wiFormat 中**全部** `{0}` 占位（Python str.replace 全量替换语义）。
     */
    fun formatWi(value: String, wiFormat: String): String {
        if (value.isEmpty()) return ""
        if (wiFormat.isBlank()) return value
        return wiFormat.replace("{0}", value)
    }
}
