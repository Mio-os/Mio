package com.mine.minechat.core.domain.voice

/**
 * 长文分段器（纯函数，JVM 可测）。
 *
 * ## 为什么必须有这一层
 *
 * TTS 服务对单次请求的文本长度有硬上限，且**各家差异极大**：OpenAI 4096 字符、
 * 硅基流动 128000、MiniMax 官方建议 >3000 就改流式。超限不是「截断」而是**直接 400**，
 * 所以「把一段长回复喂给 TTS」这件事本身就必须先切。
 *
 * 切分责任放在 domain 而不是 network：切几段、在哪切是**业务规则**（影响听感与停顿），
 * 而 network 只该关心「这一段怎么发出去」。
 *
 * ## 切分策略（按优先级）
 *
 * 1. **优先在段落边界切**（`\n\n`）——一段话一口气读完最自然；
 * 2. 段落超长时退到**句末标点**（。！？；… 及英文 `.` `!` `?`）——单段不能超上限；
 * 3. 句子仍超长时退到**逗号/顿号**等次级停顿；
 * 4. 全都没有（长串无标点）时**按上限硬切**——只能保证不超限，停顿会不自然，
 *    但这比 400 好。
 *
 * ## 不做什么
 *
 * - **不合并短段**：不把相邻小段拼到接近上限。拼合会让「一段 = 一口气」的自然停顿消失，
 *   且拼合逻辑需要回看上下文，复杂度换不来听感收益。
 * - **不清理文本**：空行、markdown 记号等原样保留——那是上游渲染层的职责，
 *   这里做清洗等于在错误的地方做决定（且可能与用户可见文本不一致）。
 * - **不处理重音/停顿标记**：那些是各家协议语法（火山 `#x#`、MiniMax `(laughs)`），
 *   属能力层载荷构建，不是分段器的事。
 */
internal object TextSegmenter {

    /** 句末标点：中英文都要，且**保留标点本身**在段尾（切掉会让朗读少了收尾语气）。 */
    private const val SENTENCE_END = "。！？!?…"

    /** 次级停顿：句子仍超长时退到这里。 */
    private const val CLAUSE_END = "，、；：,;:"

    /**
     * 把 [text] 切成若干段，每段长度 `<= maxChars`。
     *
     * - `text` 为空白 → 返回空列表（调用方据此跳过请求，不要发空文本——多数服务会 400）；
     * - `maxChars <= 0` → 抛 [IllegalArgumentException]（配置错误应在边界就炸，不要静默产出怪结果）。
     */
    fun split(text: String, maxChars: Int): List<String> {
        require(maxChars > 0) { "分段上限必须为正数（当前 $maxChars）" }
        if (text.isBlank()) return emptyList()
        if (text.length <= maxChars) return listOf(text)

        val segments = mutableListOf<String>()
        var rest = text

        while (rest.isNotEmpty()) {
            if (rest.length <= maxChars) {
                segments += rest
                break
            }
            val window = rest.substring(0, maxChars)
            val cut = bestCut(window)
            val segment = rest.substring(0, cut)
            // 防线：cut 必须真的推进，否则死循环。bestCut 保证 >= 1，这里再兜一层。
            check(cut > 0) { "分段器未推进（cut=$cut），text.length=${text.length}, maxChars=$maxChars" }
            segments += segment
            rest = rest.substring(cut)
        }
        return segments
    }

    /**
     * 在窗口内找一个切点（返回值 = 切点下标，段 = `window[0, cut)`）。
     *
     * 三级退让：段落边界 → 句末标点 → 次级停顿 → 硬切。
     * **切点必须在窗口内且 > 0**，且切出来的段**不含**被切的那个分隔符之外的任何丢失——
     * 段落边界切掉的 `\n\n` 与句末标点的处理见下方各分支注释。
     */
    private fun bestCut(window: String): Int {
        // 1) 段落边界：找最后一个 "\n\n"，保留其在段尾（读起来是自然换气）
        val para = window.lastIndexOf("\n\n")
        if (para > 0) return para + 2

        // 2) 句末标点：找最后一个句末标点，把标点留在段尾
        val sentence = window.indexOfLast { it in SENTENCE_END }
        if (sentence > 0) return sentence + 1

        // 3) 次级停顿：逗号等，同样保留标点
        val clause = window.indexOfLast { it in CLAUSE_END }
        if (clause > 0) return clause + 1

        // 4) 全无标点：按上限硬切。⚠ 注意不能切在 UTF-16 代理对中间
        //    （emoji / 部分生僻字是两个 char），否则会切出半个字符。
        return safeHardCut(window)
    }

    /**
     * 硬切时避开代理对：若窗口**末位**是高代理（`\uD800..\uDBFF`），前移一位。
     *
     * ⚠ 判据必须是**高代理**而不是低代理：窗口是 `substring(0, maxChars)`，
     * 切点落在代理对中间时，恰好在窗口里的那个字符是**高代理**（低位还在后半截）。
     * 若这里判低代理，切点就永远不会被修正——实测正是这个方向写反导致 emoji 被劈成两半。
     *
     * 为什么这不是过度设计：角色扮演里 emoji 极常见，切出孤立代理对后
     * 两段都会变成 U+FFFD（`�`），服务端读出来是一串乱码音，且**不会报错**——
     * 属「静默出错」，比 400 更难查。
     */
    private fun safeHardCut(window: String): Int {
        val at = window.length
        if (at > 1 && window[at - 1].isHighSurrogate()) return at - 1
        return at
    }
}
