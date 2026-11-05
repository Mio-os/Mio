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

// 世界书子链（assembler.py 步骤 4）：合并排序 → 位置覆盖 → 开关过滤 → 内容过宏
// → WORLD_INFO 正则 → 递归激活 → 分桶 → BEFORE/AFTER 拼接 → 深度分组 → OUTLET 写输出口。
internal object PipelineWorldInfo {

    // 子链产物（供步骤 7 SLOT 构造与 chatHistory 深度注入消费）。
    data class Outputs(
        // BEFORE(0) 桶 join 后的原文（未包 wi_format——包装属 SLOT 构造）。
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

        // 内容过宏（nz 先行）
        for (e in enabled) e.content = eng.apply(nz(e.content)) ?: ""

        // WORLD_INFO 正则：闸门 execute && 有脚本 && 配置位置含 5；纯显示皮肤剔除（ST 语义）
        if (config.regexExecute && regexScripts.isNotEmpty() &&
            RegexPlacement.WORLD_INFO in config.regexPlacements
        ) {
            val promptScripts = regexScripts.filter { PipelineRegexRouting.promptVisible(it) }
            for (e in enabled) {
                // 替换串与 trim 条目过宏
                val r = regexEngine.run(
                    e.content, promptScripts,
                    listOf(RegexPlacement.WORLD_INFO), config.regexOnlyNames,
                    macroEval = { eng.apply(it) ?: it })
                if (r.text != e.content) e.content = r.text
            }
        }

        // 激活扫描（do_activation 关闭时全量放行）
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
