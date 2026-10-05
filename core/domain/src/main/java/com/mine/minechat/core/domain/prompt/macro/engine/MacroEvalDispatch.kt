package com.mine.minechat.core.domain.prompt.macro.engine

/**
 * 文档级派发求值 —— ST `MacroCstWalker.js` 移植（三拆分之一：文档派发 + scoped 配对，方案 §10.5①）。
 * 另两拆见 MacroCallEval.kt（宏节点/参数/生料内容）与 MacroVarOps.kt（变量简写）。
 *
 * 结构差异：
 * - ST 为单例类 + chevrotain CST 遍历；此处为顶层 internal 函数 + typed AST（[MacroDocument]/[MacroCall]），
 *   evaluateDocument 的三个 typeof 前置校验在强类型下不可达，不移植（禁冗余）；
 * - #getMacroRange/#getArgumentLocation/#isRecoveryToken/#isCstNode 已内建于 AST 契约
 *   （[MacroCall.endOffset]、[MacroArgument.location]、endToken==null ≡ isInsertedInRecovery）；
 * - findUnclosedScopes/#extractMacroPadding（MacroBrowser 自动补全 UI 专用）不移植（D4）；
 * - #processScopedMacros 的 text 形参在 ST 函数体内未使用，省略；
 * - #flattenIncompleteMacro 结构适配：ST 把不完整宏的全部 token 展平为 plaintext 条目；此处仅收
 *   start/flags/identifier 与嵌套宏 —— 参数/变量值内的 token 由拼接循环的**间隙切片**逐字节复现
 *   （条目互不重叠，可观测输出等价）。
 */

/** ST EvaluationContext：当前层级文本 + 全局基准偏移 + 全程不变的 env/registry/log/engine。 */
internal class EvaluationContext(
    val text: String,
    val contextOffset: Int,
    val env: MacroEnv,
    val registry: MacroRegistry,
    val log: MacroLog,
    val engine: MacroEngine,
) {
    /** ST `{...context, text, contextOffset}`（参数/scoped 内容重解析为独立文档时用）。 */
    fun withText(text: String, contextOffset: Int): EvaluationContext =
        EvaluationContext(text, contextOffset, env, registry, log, engine)
}

/** scoped 内容范围（相对当前 context.text；startOffset > endOffset = 开闭标签紧邻的空内容）。 */
internal class ScopedContentRange(val startOffset: Int, val endOffset: Int, val closingEndOffset: Int)

/** ST DocumentItem（plaintext | macro + keepRaw/scopedContent 可变状态）。 */
internal sealed class DispatchItem {
    abstract val startOffset: Int
    abstract val endOffset: Int
}

/** 纯文本条目（文档级 token，或不完整宏展平出的 token）。 */
internal class DispatchPlaintext(override val startOffset: Int, override val endOffset: Int) : DispatchItem()

/** 宏条目（endToken 恒非空：未闭合宏已在 [collectDocumentItems] 展平）。 */
internal class DispatchMacro(val call: MacroCall) : DispatchItem() {
    override val startOffset: Int get() = call.startOffset
    override val endOffset: Int get() = call.endOffset ?: call.lastTokenEndOffset

    /** 未配对闭合标签 / 不可接受 scoped 内容的两端 → 按原文输出。 */
    var keepRaw = false

    /** 配对成功的开标签携带的内容范围（[processScopedMacros] 填充）。 */
    var scopedContent: ScopedContentRange? = null
}

/** ST evaluateDocument：收集条目 → scoped 配对 → 空条目返回原文 → 按偏移拼接。 */
internal fun evaluateDocument(context: EvaluationContext, document: MacroDocument): String {
    val items = processScopedMacros(collectDocumentItems(document), context.registry)
    if (items.isEmpty()) return context.text
    return spliceItems(context, items, context.text)
}

/** ST 拼接主循环（evaluateDocument 与 evaluateRawContent 共用）：间隙切片 + 条目求值 + scoped 光标跳跃。 */
internal fun spliceItems(context: EvaluationContext, items: List<DispatchItem>, text: String): String {
    val result = StringBuilder()
    var cursor = 0
    for (item in items) {
        if (item.startOffset > cursor) result.append(text, cursor, item.startOffset)
        if (item is DispatchMacro && !item.keepRaw) {
            result.append(evaluateMacroNode(item.call, context, item.scopedContent))
            // 带 scoped 内容的宏：光标跳过闭合标签（其区间已并入开标签求值）
            val scoped = item.scopedContent
            cursor = if (scoped != null && scoped.closingEndOffset > item.endOffset) {
                scoped.closingEndOffset + 1
            } else {
                item.endOffset + 1
            }
        } else {
            // plaintext 或 keepRaw（未配对闭合标签）：按原文输出
            result.append(text, item.startOffset, item.endOffset + 1)
            cursor = item.endOffset + 1
        }
    }
    if (cursor < text.length) result.append(text, cursor, text.length)
    return result.toString()
}

/** ST #collectDocumentItems：token → plaintext；完整宏 → macro；未闭合宏展平；按 (start, end) 排序。 */
internal fun collectDocumentItems(document: MacroDocument): List<DispatchItem> {
    val items = ArrayList<DispatchItem>()
    for (item in document.items) {
        when (item) {
            is MacroItemToken -> items += DispatchPlaintext(item.startOffset, item.endOffset)
            is MacroItemCall ->
                if (item.call.endToken == null) {
                    flattenIncompleteMacro(item.call, items)
                } else {
                    items += DispatchMacro(item.call)
                }
        }
    }
    items.sortWith(compareBy({ it.startOffset }, { it.endOffset }))
    return items
}

/**
 * ST #flattenIncompleteMacro：未闭合宏的 token 降级纯文本，嵌套完整宏仍独立求值，
 * 嵌套未闭合宏继续展平（调用方随后统一重排序）。结构适配见文件头。
 */
private fun flattenIncompleteMacro(call: MacroCall, items: MutableList<DispatchItem>) {
    items += DispatchPlaintext(call.startToken.startOffset, call.startToken.endOffset)
    for (flag in call.flags) items += DispatchPlaintext(flag.startOffset, flag.endOffset)
    call.identifier?.let { items += DispatchPlaintext(it.startOffset, it.endOffset) }
    val nested = ArrayList<MacroCall>()
    call.arguments?.args?.forEach { arg -> arg.items.forEach { if (it is MacroItemCall) nested += it.call } }
    call.variable?.operator?.value?.items?.forEach { if (it is MacroItemCall) nested += it.call }
    for (nestedCall in nested) {
        if (nestedCall.endToken != null) items += DispatchMacro(nestedCall)
        else flattenIncompleteMacro(nestedCall, items)
    }
}

/** ST #extractMacroInfo（私有版）：变量表达式/空名 → null；isClosing = flags 含 `/`。 */
private fun extractMacroInfo(call: MacroCall): MacroNodeInfo? {
    if (call.variable != null) return null // 变量表达式不支持 scoped 内容
    val name = call.name
    if (name.isEmpty()) return null
    return MacroNodeInfo(name, call.flags.any { it.text == "/" })
}

private class MacroNodeInfo(val name: String, val isClosing: Boolean)

/** ST 配对循环中间态（index = 在 items 中的条目索引）。 */
private class MacroInfo(val index: Int, val item: DispatchMacro, val name: String, val isClosing: Boolean) {
    var matched = false
}

/**
 * ST #processScopedMacros：只处理**最外层**配对（嵌套 scope 在内容重解析时发现）；
 * 不可接受 scoped 内容的配对与未配对闭合标签 → keepRaw 原文输出；
 * 配对成功 → 开标签挂 [ScopedContentRange]，闭合标签与全部中间条目移除（内容按生料切片重解析）。
 */
internal fun processScopedMacros(items: List<DispatchItem>, registry: MacroRegistry): List<DispatchItem> {
    val macroInfos = ArrayList<MacroInfo>()
    for (i in items.indices) {
        val item = items[i]
        if (item !is DispatchMacro) continue
        val info = extractMacroInfo(item.call) ?: continue
        macroInfos += MacroInfo(i, item, info.name, info.isClosing)
    }

    val pairs = ArrayList<Pair<Int, Int>>() // openingIndex to closingIndex（条目索引）
    val insideScope = HashSet<Int>()
    for (i in macroInfos.indices) {
        val openInfo = macroInfos[i]
        // 跳过闭合标签、已配对、位于其他 scope 内部的条目
        if (openInfo.isClosing || openInfo.matched || openInfo.index in insideScope) continue
        val closingIdx = findMatchingClosingMacro(macroInfos, i, registry)
        if (closingIdx == -1) continue
        if (!canAcceptScopedContent(openInfo.item.call, openInfo.name, registry)) {
            // 宏不能接受 scoped 内容（list 宏 / 元数不符）→ 两端按原文输出
            openInfo.item.keepRaw = true
            macroInfos[closingIdx].item.keepRaw = true
            openInfo.matched = true
            macroInfos[closingIdx].matched = true
            continue
        }
        openInfo.matched = true
        macroInfos[closingIdx].matched = true
        val closingIndex = macroInfos[closingIdx].index
        pairs += openInfo.index to closingIndex
        // 配对区间内的条目标记为 scope 内部（内容重解析时再处理）
        for (j in openInfo.index + 1 until closingIndex) insideScope += j
    }

    for (info in macroInfos) {
        if (info.isClosing && !info.matched) info.item.keepRaw = true
    }
    if (pairs.isEmpty()) return items

    val itemsToRemove = HashSet<Int>()
    for ((openingIndex, closingIndex) in pairs) {
        val openingItem = items[openingIndex] as DispatchMacro
        val closingItem = items[closingIndex] as DispatchMacro
        openingItem.scopedContent = ScopedContentRange(
            startOffset = openingItem.endOffset + 1,
            endOffset = closingItem.startOffset - 1,
            closingEndOffset = closingItem.endOffset,
        )
        itemsToRemove += closingIndex
        for (j in openingIndex + 1 until closingIndex) itemsToRemove += j
    }
    return items.filterIndexed { index, _ -> index !in itemsToRemove }
}

/** ST #canAcceptScopedContent：未注册 → true（后续按未注册宏处理）；list 宏 → false；元数 +1 须落在 [min, max]。 */
private fun canAcceptScopedContent(call: MacroCall, name: String, registry: MacroRegistry): Boolean {
    val def = registry.getPrimaryMacro(name) ?: return true
    if (def.list != null) return false // list 尾巴宏不支持 scoped 内容
    val newArgCount = (call.arguments?.args?.size ?: 0) + 1
    return newArgCount >= def.minArgs && newArgCount <= def.maxArgs
}

/** ST #findMatchingClosingMacro：同名（大小写不敏感）+ 深度计数；仅可接受 scoped 内容的开标签增深。 */
private fun findMatchingClosingMacro(macroInfos: List<MacroInfo>, openingIdx: Int, registry: MacroRegistry): Int {
    val targetName = macroInfos[openingIdx].name
    var depth = 1
    for (i in openingIdx + 1 until macroInfos.size) {
        val info = macroInfos[i]
        if (!info.name.equals(targetName, ignoreCase = true)) continue
        if (info.matched) continue
        if (info.isClosing) {
            depth--
            if (depth == 0) return i
        } else if (canAcceptScopedContent(info.item.call, info.name, registry)) {
            depth++
        }
    }
    return -1
}
