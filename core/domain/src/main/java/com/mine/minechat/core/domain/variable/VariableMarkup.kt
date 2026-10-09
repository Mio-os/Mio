package com.mine.minechat.core.domain.variable

/**
 * 标记块扫描 + 遮蔽（MVU `update/structured_update.ts` 的 `scanUpdateMarkup` / `findUpdateMarkupBlocks`
 * 子集，`:24` / `:204`）。
 *
 * ## 认得的标签（`structured_update.ts:120`，大小写不敏感、可带 `/`）
 * - **补丁块**（名字以 `json` 开头，`:130`）：`<JSONPatch>` / `<json_patch>` → 内容按 JSONPatch 方言解析；
 * - **更新块**：`<UpdateVariable>` / `<VariableUpdate>` / `<Update>` → 内容走脚本式命令扫描；
 * - **思考区**：` thinking` / `<thinking>` / `<reasoning>` / `<analysis>` / `<analyze>` → **整段遮蔽**，
 *   里面的命令**不执行**（模型常在思考里演示命令，不遮蔽会把示例当真执行）。
 *
 * ## 两种遮蔽（都是等长空格替换，偏移严格对齐原文）
 *  - 思考区**恒**遮蔽；
 *  - 补丁块**额外**遮蔽（MVU `:474-480` 的理由：补丁里长得像命令的字符串**是数据**，不能再当命令跑一遍）。
 *  ⇒ [VariableMarkupScan.visible] 就是 [CommandExtractor] 的扫描面。
 *
 * ## 与 MVU 的差异（M1 有意收窄，记入方案 §5.9）
 * MVU 的扫描器还带「markdown 围栏当行边界」「YAML 模式探测」「`<!-- mvu:discard-incomplete-json-patch -->`
 * 显式丢弃标记」等分支；M1 只做：**未闭合的补丁块一律丢弃**（与 MVU `filter(block => block.closed)`
 * 净效果一致），**未闭合的更新块照常提取**（MVU 同样容忍，见 `incremental_repair.ts:223`）。
 */
internal object VariableMarkup {

    private val TAG = Regex(
        """<\s*(/?)\s*(updatevariable|variableupdate|update|jsonpatch|json_patch|think|thinking|reasoning|analysis|analyze)\b[^>]*>""",
        RegexOption.IGNORE_CASE,
    )

    private val THINKING_TAGS = setOf("think", "thinking", "reasoning", "analysis", "analyze")

    /**
     * @param visible 遮蔽后的等长文本（补丁块 + 思考区 → 空格）
     * @param updateBlocks 更新块（**含未闭合的**；用于区分「没有块」与「有块但没命令」）
     * @param patchBlocks 补丁块（**只含已闭合的** —— 未闭合的铁定是半截 JSON，解析必失败）
     * @param rawUpdate **全部**块的原文拼接（含标签、按出现顺序，补丁块也在内）——直接落 `raw_update`，
     *   作为逐楼重演的唯一依据。**必须含补丁块**：一条只有 `<JsonPatch>` 的消息若丢了这段，
     *   重演时就成了空操作。
     */
    data class VariableMarkupScan(
        val visible: String,
        val updateBlocks: List<MarkupBlock>,
        val patchBlocks: List<MarkupBlock>,
        val rawUpdate: String,
    )

    /** [start, end) = 含标签的整块；[contentStart, contentEnd) = 标签之间的内容。 */
    data class MarkupBlock(
        val start: Int,
        val contentStart: Int,
        val contentEnd: Int,
        val end: Int,
        val closed: Boolean,
        val isPatch: Boolean,
    )

    private class OpenTag(
        val name: String,
        val tagStart: Int,
        val contentStart: Int,
        val isThinking: Boolean,
        val isPatch: Boolean,
    )

    fun scan(text: String): VariableMarkupScan {
        val blocks = mutableListOf<MarkupBlock>()
        val thinkingRanges = mutableListOf<IntRange>()
        val stack = ArrayDeque<OpenTag>()

        fun emit(tag: OpenTag, regionEnd: Int, contentEnd: Int, closed: Boolean) {
            if (tag.isThinking) {
                thinkingRanges += tag.tagStart until regionEnd
                return
            }
            blocks += MarkupBlock(
                start = tag.tagStart,
                contentStart = tag.contentStart,
                contentEnd = contentEnd,
                end = regionEnd,
                closed = closed,
                isPatch = tag.isPatch,
            )
        }

        for (match in TAG.findAll(text)) {
            val name = match.groupValues[2].lowercase()

            if (match.groupValues[1] != "/") {
                stack.addLast(
                    OpenTag(
                        name = name,
                        tagStart = match.range.first,
                        contentStart = match.range.last + 1,
                        isThinking = name in THINKING_TAGS,
                        isPatch = name.startsWith("json"),
                    )
                )
                continue
            }

            // 闭合标签：认栈里最近的同名者；它之上若压着未闭合的其它标签，一并按「到本闭合标签起点为止」收尾
            val target = stack.lastOrNull { it.name == name } ?: continue
            while (true) {
                val top = stack.removeLast()
                val isTarget = top === target
                emit(
                    tag = top,
                    regionEnd = match.range.last + 1,
                    contentEnd = match.range.first,
                    closed = isTarget,
                )
                if (isTarget) break
            }
        }

        // 收尾：仍未闭合的标签，内容与区域都延伸到文本末尾
        while (stack.isNotEmpty()) {
            emit(tag = stack.removeLast(), regionEnd = text.length, contentEnd = text.length, closed = false)
        }

        val ordered = blocks.sortedBy { it.start }
        val masked = StringBuilder(text)
        for (range in thinkingRanges) {
            for (i in range) masked[i] = ' '
        }
        for (block in ordered) {
            // ⚠ 未闭合的补丁块**也要遮**：它的 end 已延伸到文本末尾（`structured_update.ts:229-230`），
            // 所以一个没写完的 <JsonPatch> 会把它之后的正文全部遮掉 —— 这是 MVU 的可观察行为
            // （`update_variables.ts:474-480` 用的是**全部** patch 块，不是只挑 closed 的）。
            if (!block.isPatch) continue
            for (i in block.start until block.end) masked[i] = ' '
        }

        return VariableMarkupScan(
            visible = masked.toString(),
            updateBlocks = ordered.filterNot { it.isPatch },
            patchBlocks = ordered.filter { it.isPatch && it.closed },
            rawUpdate = ordered.joinToString("\n") { text.substring(it.start, it.end) },
        )
    }
}