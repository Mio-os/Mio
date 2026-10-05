package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver
import com.mine.minechat.core.domain.prompt.regex.RegexEngine
import com.mine.minechat.core.domain.prompt.worldbook.DepthGroup
import com.mine.minechat.core.domain.prompt.worldbook.WorldBookActivator
import com.mine.minechat.core.domain.prompt.worldbook.WorldBookBuckets
import com.mine.minechat.core.domain.prompt.worldbook.WorldBookDepthGrouper
import com.mine.minechat.core.domain.prompt.worldbook.WorldBookLayout
import com.mine.minechat.core.domain.prompt.worldbook.WorldBookMerger
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.WorldInfoPosition

/**
 * 世界书子链（对照 assembler.py 步骤 4「世界书」整段）：
 * 合并排序 → 位置覆盖 → 条目开关过滤 → 内容过宏（ST 源码条目 content 走 substituteParams）
 * → WORLD_INFO(5) 正则（getRegexedString）→ 递归激活（checkWorldInfo，扫描文本=历史原文）
 * → 8 位分桶 → BEFORE/AFTER 拼接 → @深度分组 → OUTLET 写宏引擎输出口。
 *
 * 忠实细节：
 *  - WORLD_INFO 正则的执行位置恒 [WORLD_INFO]（不用配置的全量 placements），但**闸门**要求
 *    WORLD_INFO ∈ config.regexPlacements（Python `if RX.PLACEMENT_WORLD_INFO in pl`）；
 *  - 纯显示皮肤（markdownOnly && !promptOnly）不进 prompt 通道 → 条目前先经
 *    [PipelineRegexRouting.promptVisible] 剔除（ST 语义，st_req.txt 实证：WI 块零注入）；
 *  - OUTLET 非空才整体替换 outlets（Python `if WI_OUTLET: eng.outlets = {...}`）；
 *  - AN_TOP/AN_BOTTOM/EM_TOP/EM_BOTTOM 分桶后 Python 未消费 → 同样不消费；
 *  - 激活后 `_idx` 重打标在 Python 为死代码（下游只读 order/depth/role/uid）→ 不移植。
 */
internal object PipelineWorldInfo {

    /** 子链产物（步骤 7 SLOT 构造与 chatHistory 深度注入消费）。 */
    data class Outputs(
        /** BEFORE(0) 桶 join 后的原文（未包 wi_format——包装属 SLOT 构造，对照 format_wi 时机）。 */
        val wiBefore: String,
        val wiAfter: String,
        val depthGroups: List<DepthGroup>,
    )

    private val regexEngine = RegexEngine()

    fun run(
        buckets: WorldBookBuckets,
        config: PipelineConfig,
        eng: TavernMacroResolver,
        regexScripts: List<RegexScript>,
        scanText: String,
    ): Outputs {
        val merged = WorldBookMerger.merge(
            buckets, config.wiStrategy, config.wiAscending, config.wiTieBreak)
        WorldBookMerger.applyOverrides(merged, config.wiPositionOverrides)
        val enabled = if (config.wiOnlyEnabled) merged.filter { it.enabled } else merged

        // 内容过宏（nz 先行，对照 `eng.apply(nz(e['content']))`）
        for (e in enabled) e.content = eng.apply(nz(e.content)) ?: ""

        // WORLD_INFO 正则：闸门 execute && 有脚本 && 配置位置含 5；纯显示皮肤剔除（ST 语义）
        if (config.regexExecute && regexScripts.isNotEmpty() &&
            RegexPlacement.WORLD_INFO in config.regexPlacements
        ) {
            val promptScripts = regexScripts.filter { PipelineRegexRouting.promptVisible(it) }
            for (e in enabled) {
                // macroEval = ST engine.js:444/:460（替换串与 trim 条目过 substituteParams）
                val r = regexEngine.run(
                    e.content, promptScripts,
                    listOf(RegexPlacement.WORLD_INFO), config.regexOnlyNames,
                    macroEval = { eng.apply(it) ?: it })
                if (r.text != e.content) e.content = r.text
            }
        }

        // 激活扫描（do_activation 关闭时全量放行，对照 Python if 分支）
        val activated = if (config.wiDoActivation) {
            WorldBookActivator.activateRecursive(
                enabled, scanText, config.wiRecursionRounds).activated
        } else {
            enabled
        }

        val byPos = WorldBookLayout.splitByPosition(activated)
        val atDepth = byPos.getValue(WorldInfoPosition.AT_DEPTH)
        val outlets = byPos.getValue(WorldInfoPosition.OUTLET)
        if (outlets.isNotEmpty()) {
            eng.outlets.clear()
            for (e in outlets) eng.outlets[e.uid] = e.content
        }
        return Outputs(
            wiBefore = WorldBookLayout.join(byPos.getValue(WorldInfoPosition.BEFORE)),
            wiAfter = WorldBookLayout.join(byPos.getValue(WorldInfoPosition.AFTER)),
            depthGroups = if (config.wiInjectDepth && atDepth.isNotEmpty()) {
                WorldBookDepthGrouper.group(atDepth)
            } else {
                emptyList()
            },
        )
    }
}
