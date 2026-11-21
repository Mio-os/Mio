package com.mine.minechat.core.domain.prompt.macro.engine

// 宏节点与嵌套内容求值（ST MacroCstWalker.js 移植）；文档级派发见 MacroEvalDispatch.kt，变量简写见 MacroVarOps.kt
// 不变量：进入此层的宏必完整闭合（未闭合宏已被上层展平）

// 已求值参数 + 原文范围，用于 rawInner 回填
private class EvaluatedArg(val value: String, val startOffset: Int, val endOffset: Int)

// 求值单个宏调用：变量简写走变量分支；普通宏收参数与 scoped 内容，按偏移回填后交 resolveMacro
internal fun evaluateMacroNode(call: MacroCall, context: EvaluationContext, scopedContent: ScopedContentRange? = null): String {
    call.variable?.let { return evaluateVariableExpr(it, context) }

    val text = context.text
    val name = call.name
    val flags = parseFlags(call.flags.map { it.text })
    val endToken = checkNotNull(call.endToken) { "Incomplete macro reached evaluateMacroNode: $name" }
    val rangeEnd = endToken.endOffset
    val innerStart = call.startToken.endOffset + 1
    val innerEnd = endToken.startOffset - 1

    // delayArgResolution：参数保留原文，不求值嵌套宏（ST：MacroRegistry.getMacro，别名条目继承主定义字段）
    val delayArgResolution = context.registry.getMacro(name)?.delayArgResolution == true

    val args = ArrayList<String>()
    val rawArgs = ArrayList<String>()
    val evaluatedArguments = ArrayList<EvaluatedArg>()

    for (arg in call.arguments?.args.orEmpty()) {
        val location = arg.location
        val rawArgText = if (location != null) text.substring(location.first, location.last + 1) else ""
        rawArgs += rawArgText
        val argValue = if (delayArgResolution) rawArgText else evaluateArgumentNode(arg, context)
        args += argValue
        if (location != null) evaluatedArguments += EvaluatedArg(argValue, location.first, location.last)
    }

    if (scopedContent != null) {
        if (scopedContent.startOffset > scopedContent.endOffset) {
            // 开闭标签紧邻：空 scoped 内容（不进 rawInner 回填）
            args += ""
            rawArgs += ""
        } else {
            val rawScopedText = text.substring(scopedContent.startOffset, scopedContent.endOffset + 1)
            rawArgs += rawScopedText
            val scopedValue = if (delayArgResolution) {
                rawScopedText
            } else {
                val evaluated = evaluateScopedContent(scopedContent, context)
                // 未设 '#'（preserveWhitespace）时自动 trim scoped 内容
                if (flags.preserveWhitespace) evaluated else MacroEngine.trimScopedContent(evaluated)
            }
            args += scopedValue
            evaluatedArguments += EvaluatedArg(scopedValue, scopedContent.startOffset, scopedContent.endOffset)
        }
    }

    evaluatedArguments.sortBy { it.startOffset }

    // rawInner：已求值参数按原文偏移回填（保留分隔符/空白等间隙），供未注册宏原文回装与 handler raw 消费
    val rawInner = buildString {
        if (innerStart <= innerEnd) {
            var cursor = innerStart
            for (entry in evaluatedArguments) {
                if (entry.startOffset > cursor) append(text, cursor, entry.startOffset)
                append(entry.value)
                cursor = entry.endOffset + 1
            }
            if (cursor <= innerEnd) append(text, cursor, innerEnd + 1)
        }
    }

    val invocation = MacroInvocation(
        name = name,
        args = args,
        rawArgs = rawArgs,
        rawInner = rawInner,
        rawWithBraces = text.substring(call.startOffset, rangeEnd + 1),
        flags = flags,
        isScoped = scopedContent != null,
        env = context.env,
        range = call.startOffset..rangeEnd,
        globalOffset = context.contextOffset + call.startOffset,
    )
    return context.engine.resolveMacro(invocation, context.log)
}

// 参数原文切出 → 独立重解析求值
private fun evaluateArgumentNode(arg: MacroArgument, context: EvaluationContext): String {
    val location = arg.location ?: return ""
    val rawContent = context.text.substring(location.first, location.last + 1)
    return evaluateRawContent(rawContent, context.contextOffset + location.first, context)
}

// scoped 内容切出 → 复用 [evaluateRawContent]
private fun evaluateScopedContent(scoped: ScopedContentRange, context: EvaluationContext): String {
    val rawContent = context.text.substring(scoped.startOffset, scoped.endOffset + 1)
    return evaluateRawContent(rawContent, context.contextOffset + scoped.startOffset, context)
}

// 生料重解析为独立文档求值；语法 warning 只在顶层记一次，此处不记
private fun evaluateRawContent(rawContent: String, newContextOffset: Int, context: EvaluationContext): String {
    if (rawContent.isEmpty()) return ""
    val document = MacroParser.parseDocument(rawContent).document ?: return rawContent
    val contentContext = context.withText(rawContent, newContextOffset)
    val items = processScopedMacros(collectDocumentItems(document), context.registry)
    if (items.isEmpty()) return rawContent
    return spliceItems(contentContext, items, rawContent)
}
