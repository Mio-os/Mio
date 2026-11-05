package com.mine.minechat.core.tools.local.webgrab

// 抓取结果的组装：按参数语义顺序（抓 → 定格式 → 截取 → 脚本筛选 → 加头尾）拼回给模型的文本。
// 失败一律返回 Result.Fail 的可读原因，不返回空串。
internal object WebGrabComposer {

    // 组装结果：成功带最终文本，失败带可读原因（❌ 前缀由工具层加）。
    sealed interface Result {
        data class Ok(val text: String) : Result
        data class Fail(val reason: String) : Result
    }

    // compose：raw=原始文本；format=第 2 参；slice=第 3 参区间（null=全文）；script=第 4 参（空白=不筛选）；
    // finalUrl=重定向后地址（写进头部）；truncated=引擎侧是否触顶截断。
    fun compose(
        raw: String,
        format: GrabFormat,
        slice: WebGrabFilter.Slice?,
        script: String?,
        finalUrl: String,
        truncated: Boolean,
    ): Result {
        // 只有 Markdown 走排版修正；HTML 档必须逐字保留（模型要的就是原始结构）
        var text = if (format == GrabFormat.MARKDOWN) WebGrabFilter.tidyMarkdown(raw) else raw
        if (text.isBlank()) {
            return Result.Fail(
                "抓取成功但内容为空：页面可能是纯 JS 渲染且尚未产出正文，或被反爬拦截。" +
                    "可换 format=html 取源码确认（当前地址：$finalUrl）",
            )
        }

        val total = text.length
        val (sliced, didSlice) = WebGrabFilter.slice(text, slice)

        if (!script.isNullOrBlank()) {
            text = try {
                WebGrabFilter.applyScript(sliced, script)
            } catch (e: IllegalArgumentException) {
                return Result.Fail(e.message ?: "script 参数非法")
            }
            if (text.isBlank()) {
                return Result.Fail("script 未匹配到任何内容（script=$script，参与匹配 ${sliced.length} 字符）")
            }
        } else {
            text = sliced
        }

        val sb = StringBuilder(text.length + 160)
        sb.append("【").append(format.wire).append("】").append(finalUrl).append('\n')
        if (didSlice || truncated) {
            sb.append("（页面共 ").append(total).append(" 字符")
            if (didSlice) sb.append("，已按 slice 截取")
            if (truncated) sb.append("，超过单次上限已截断")
            sb.append("）\n")
        }
        sb.append('\n').append(text)
        return Result.Ok(sb.toString())
    }
}
