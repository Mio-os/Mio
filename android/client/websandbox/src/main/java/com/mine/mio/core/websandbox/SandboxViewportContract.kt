package com.mine.mio.core.websandbox

import android.view.ViewGroup
import android.webkit.WebView
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

// 沙箱 WebView 视口契约：防止 wrap_content 触发 Chromium 排版视口塌 0（vh/vmin 归零），并提供 HTML head 注入与校准。

// 无 viewport meta 的页面补契约；自带则原样返回。
fun ensureViewportMeta(html: String): String =
    if (html.contains("name=\"viewport\"", ignoreCase = true) || html.contains("name='viewport'", ignoreCase = true)) {
        html
    } else {
        injectIntoHead(html, "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
    }

private val HEAD_OPEN_TAG_REGEX = Regex("<head(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE)

// 注入片段插到 <head> 开标签后（无 head 则前置）；供 viewport meta / 主题 CSS / 桥垫片共用。
fun injectIntoHead(html: String, inject: String): String {
    val match = HEAD_OPEN_TAG_REGEX.find(html) ?: return inject + html
    val insertAt = match.range.last + 1
    return html.substring(0, insertAt) + inject + html.substring(insertAt)
}

// 供源侧钉高兜底：仅在异常设备实测 vh 通道坏时将 body 高度以 CSS px 钉进 <head>。
fun pinBodyHeightAtSource(html: String, cssHeightPx: Int): String =
    injectIntoHead(
        html,
        "<style id=\"mc-vh-pin\">body{height:${cssHeightPx}px!important}</style>" +
            "<script>addEventListener('resize',function(){var s=document.getElementById('mc-vh-pin');" +
            "if(s){s.textContent='body{height:'+innerHeight+'px!important}';}});</script>",
    )

const val CALIBRATE_VH_JS = "(function(){if(!document.body)return 'na';var d=document.createElement('div');" +
    "d.style.cssText='position:absolute;left:0;top:0;width:10px;height:100vh';document.body.appendChild(d);" +
    "var h=getComputedStyle(d).height;d.remove();return h;})()"

const val REPAIR_VH_JS = "(function(){" +
    "var d=document.createElement('div');" +
    "d.style.cssText='position:absolute;left:0;top:0;width:10px;height:100vh';" +
    "document.body.appendChild(d);var vh=parseFloat(getComputedStyle(d).height)||0;d.remove();" +
    "var h=parseFloat(getComputedStyle(document.body).height)||0;" +
    "if(vh<1&&innerHeight>200){var f=function(){document.body.style.setProperty('height'," +
    "innerHeight+'px','important');};f();addEventListener('resize',f);" +
    "return 'repaired:vh='+vh+' bodyH='+h;}" +
    "return 'ok:vh='+vh+' bodyH='+h;})()"

const val VIEWPORT_CHANNEL_BATTERY_JS = "(function(){var o={};function el(css){var d=document.createElement('div');" +
    "d.style.cssText=css;document.body.appendChild(d);return d;}" +
    "o.vh=getComputedStyle(el('position:absolute;left:0;top:0;width:10px;height:100vh;visibility:hidden')).height;" +
    "o.vw=getComputedStyle(el('position:absolute;left:0;top:0;height:10px;width:100vw;visibility:hidden')).width;" +
    "o.vmin=getComputedStyle(el('position:absolute;left:0;top:0;width:10px;height:100vmin;visibility:hidden')).height;" +
    "var p=el('position:absolute;left:0;top:0;width:10px;height:200px;visibility:hidden');" +
    "var k=document.createElement('div');k.style.cssText='height:50%';p.appendChild(k);" +
    "o.pctDef=getComputedStyle(k).height;" +
    "o.fixedPct=getComputedStyle(el('position:fixed;left:0;top:0;width:10px;height:100%;visibility:hidden')).height;" +
    "o.bodyH=getComputedStyle(document.body).height;o.icb=document.documentElement.clientHeight;" +
    "return JSON.stringify(o);})()"

suspend fun evalWebViewJs(view: WebView, script: String): String? =
    suspendCancellableCoroutine { cont ->
        view.evaluateJavascript(script) { if (cont.isActive) cont.resume(it) }
    }

suspend fun calibrateVhChannel(view: WebView): Boolean {
    val raw = evalWebViewJs(view, CALIBRATE_VH_JS)?.trim('"')?.removeSuffix("px")?.toFloatOrNull()
    return raw != null && raw < 1f
}

// 布局模式绊线断言：LP.height=WRAP_CONTENT 时立即记录错误日志，避免静默塌 vh。
fun assertNotWrapContentHeight(view: WebView, owner: String) {
    val lp = view.layoutParams ?: return
    if (lp.height == ViewGroup.LayoutParams.WRAP_CONTENT) {
        MineLog.e(
            TAG_SANDBOX_VIEWPORT,
            "布局模式断言失败：WebView LP.height=WRAP_CONTENT（owner=$owner）⇒ " +
                "Chromium 将把排版视口高强制置 0、vh/vmin 全塌 0。请显式设置 MATCH_PARENT×MATCH_PARENT。",
        )
    }
}

const val TAG_SANDBOX_VIEWPORT = "SandboxViewport"
