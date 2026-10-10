package com.mine.minechat.core.domain.variable

import com.mine.minechat.core.model.WorldBook

/**
 * MVU ①启用判定（`is_extra_model_supported.ts:4-18` + `variable_def.ts:316-317` 的纯函数移植）：
 * **任一**世界书条目的**标题**（= ST lorebook 的 `comment` 字段）含 `[mvu_update]` 或 `[mvu_plot]`
 * 标记 ⇒ 该助手的变量更新链启用（此后每条助手消息落库后都要跑 ⑤解析合成）。
 *
 * 权威语义（逐条对源码）：
 *  - 正则 = `/\[mvu_update\]/i`、`/\[mvu_plot\]/i`——**大小写不敏感、子串匹配**（标题里夹着算命中）；
 *  - `entries.some(...)` **不过滤条目启用态** ⇒ 禁用条目照算（与 [InitVarLoader] 同款；启用判定
 *    是「这张卡声明了 MVU」的静态事实，不是「本轮注入了什么」的动态事实）；
 *  - 只查 **comment/标题**，不查条目正文——正文里写 `[mvu_update]` 不算声明。
 *
 * 与宿主的口径差（记入方案 §3.1 落地注记）：宿主只查角色卡**主世界书**
 * （`getCurrentCharPrimaryLorebook`），MineChat 无「主书」概念 ⇒ 扫**助手绑定的全部书**
 * （引用书 + 私有书，由调用方取好传入）——判据更宽，但「声明了才启用」的语义不变。
 */
object VariableEnablement {

    private val UPDATE = Regex("\\[mvu_update\\]", RegexOption.IGNORE_CASE)
    private val PLOT = Regex("\\[mvu_plot\\]", RegexOption.IGNORE_CASE)

    /** [books] = 调用方取好的助手绑定书（引用 + 私有）；书级 [WorldBook.enabled] 是休眠字段、不参与。 */
    fun isUpdateEnabled(books: List<WorldBook>): Boolean =
        books.any { book -> book.entries.any { UPDATE.containsMatchIn(it.title) || PLOT.containsMatchIn(it.title) } }
}
