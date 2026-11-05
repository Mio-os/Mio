package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.webkit.WebView
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

// 定格键的 DOM 摄取：克隆序列化 + 摘 <script>（脚本已跑过一遍，带 script 再喂引擎 = 第二遍跑：重复追加/状态重置/重新随机）。
// doctype 跟随原页、清扫注入痕迹；克隆路保证活页零副作用（失败路径页面原样保留）。
internal object RichFreezeCapture {

    // 活页执行 JS：克隆 documentElement → 摘 #mc-vh-pin → 摘全部 <script> → doctype 跟随 + outerHTML 序列化返回。
    internal const val FREEZE_CAPTURE_JS = "(function(){" +
        "var c=document.documentElement.cloneNode(true);" +
        "var p=c.querySelector('#mc-vh-pin');if(p)p.remove();" +
        "var s=c.querySelectorAll('script');for(var i=0;i<s.length;i++)s[i].remove();" +
        "return (document.doctype?'<!DOCTYPE html>':'')+c.outerHTML;})()"

    // 抓取活页当前 DOM；null = 失败，调用方按定格失败处理（旧快照保留）；活页零突变。
    suspend fun captureLiveDocument(view: WebView): String? {
        val raw = evalWebViewJs(view, FREEZE_CAPTURE_JS) ?: return null
        return decodeEvalJson(raw)?.takeIf { it.isNotBlank() }
    }
}

// evaluateJavascript 回传值解码（JSON 编码串 → 文本）；null 字面量/非字符串/解码失败/空入参 ⇒ null。纯 JVM 可测。
internal fun decodeEvalJson(raw: String?): String? = runCatching {
    (Json.parseToJsonElement(raw ?: return null) as? JsonPrimitive)?.takeIf { it.isString }?.content
}.getOrNull()
