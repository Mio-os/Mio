package com.mine.minechat.core.tools.local.webgrab

/**
 * 抓取结果的组装（**纯 Kotlin**，零 Android ⇒ 可 JVM 单测）：
 * 把「抓到的原始文本」按工具四个参数的语义组装成回给模型的那段文本。
 *
 * 处理顺序 = 参数语义顺序，**不可调换**：
 * 抓 → 定格式（Markdown 排版修正）→ 第 3 参截取 → 第 4 参脚本筛选 → 加头尾。
 *
 * 所有失败分支都返回 [Result.Fail] 的可读原因（工具层据此置 isError），
 * 不返回空串——模型拿到空串会当成「页面没内容」而误判整条链路。
 */
internal object WebGrabComposer {

    /** 组装结果：成功带最终文本，失败带可读原因（不含 `❌` 前缀，由工具层加）。 */
    sealed interface Result {
        data class Ok(val text: String) : Result
        data class Fail(val reason: String) : Result
    }

    /**
     * @param raw 引擎抓回的原始文本
     * @param format 第 2 参已解析的格式
     * @param slice 第 3 参已解析的截取区间（null = 全文）
     * @param script 第 4 参原始脚本串（空白 = 不筛选）
     * @param finalUrl 重定向后的最终地址（写进头部，模型可据此判断是否被抓到了登录页/错误页）
     * @param truncated 引擎侧是否触顶截断
     */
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
