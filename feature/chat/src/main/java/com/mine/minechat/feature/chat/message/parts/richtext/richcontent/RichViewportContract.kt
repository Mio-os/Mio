package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import com.mine.minechat.core.model.log.MineLog
import kotlin.coroutines.resume

// 富内容 WebView 的视口契约补齐：wrap_content 布局模式下 Chromium 会把排版视口高强制置 0（vh/vmin 塌 0，
// 而 innerHeight 等可见侧照常；触发面是子 View 的 LayoutParams）。根治 = 工厂侧显式 MATCH_PARENT，本文件两剂为异常兜底。

// 无 viewport meta 的 AI 页补契约；自带则原样返回。
internal fun ensureViewportMeta(html: String): String =
    if (html.contains("name=\"viewport\"", ignoreCase = true) || html.contains("name='viewport'", ignoreCase = true)) {
        html
    } else {
        injectIntoHead(html, "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
    }

// 注入片段插到 <head> 开标签后（无 head 则前置）；供 meta / 钉高样式共用。
internal fun injectIntoHead(html: String, inject: String): String {
    val headIdx = html.indexOf("<head", ignoreCase = true)
    if (headIdx < 0) return inject + html
    val close = html.indexOf('>', headIdx)
    return html.substring(0, close + 1) + inject + html.substring(close + 1)
}

// 首帧即居中的供源侧钉高：calibrateVhChannel 判定（每进程一次）后把 body 高度以 CSS px 钉进 <head>，首帧绘制即正确；
// resize 由注入脚本同步更新。⚠ 工厂侧已显式 MATCH_PARENT 根治，本剂正常不触发，保留作异常兜底。
internal fun pinBodyHeightAtSource(html: String, cssHeightPx: Int): String =
    injectIntoHead(
        html,
        "<style id=\"mc-vh-pin\">body{height:${cssHeightPx}px!important}</style>" +
            "<script>addEventListener('resize',function(){var s=document.getElementById('mc-vh-pin');" +
            "if(s){s.textContent='body{height:'+innerHeight+'px!important}';}});</script>",
    )

// 校准探针：当前文档插隔离 100vh 元素读计算高；<1px = 通道坏。无 body 返回 na。
internal const val CALIBRATE_VH_JS = "(function(){if(!document.body)return 'na';var d=document.createElement('div');" +
    "d.style.cssText='position:absolute;left:0;top:0;width:10px;height:100vh';document.body.appendChild(d);" +
    "var h=getComputedStyle(d).height;d.remove();return h;})()"

// vh 契约兜底修复脚本：直接探 vh 通道（插隔离 100vh 元素读计算高），vh<1 且 innerHeight>200 ⇒ 钉 body 高 + resize 跟随；
// 健康页零触碰（实测 vh/bodyH 进日志）。
internal const val REPAIR_VH_JS = "(function(){" +
    "var d=document.createElement('div');" +
    "d.style.cssText='position:absolute;left:0;top:0;width:10px;height:100vh';" +
    "document.body.appendChild(d);var vh=parseFloat(getComputedStyle(d).height)||0;d.remove();" +
    "var h=parseFloat(getComputedStyle(document.body).height)||0;" +
    "if(vh<1&&innerHeight>200){var f=function(){document.body.style.setProperty('height'," +
    "innerHeight+'px','important');};f();addEventListener('resize',f);" +
    "return 'repaired:vh='+vh+' bodyH='+h;}" +
    "return 'ok:vh='+vh+' bodyH='+h;})()"

// 视口通道隔离电池：分辨坏在哪条通道（vh/vw/vmin 解析、定高父级百分比、fixed 包含块、body 现状）。
internal const val VIEWPORT_CHANNEL_BATTERY_JS = "(function(){var o={};function el(css){var d=document.createElement('div');" +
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

// evaluateJavascript 挂起包装。
internal suspend fun evalWebViewJs(view: android.webkit.WebView, script: String): String? =
    kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        view.evaluateJavascript(script) { cont.resume(it) }
    }

// vh 通道校准（每进程一次）：当前文档插隔离 100vh 元素读计算高；坏 ⇒ 供源侧钉高。
// ⚠ 本判据只应在真·异常布局路径上为 true（工厂侧已显式 MATCH_PARENT 根治）。
internal suspend fun calibrateVhChannel(view: android.webkit.WebView): Boolean {
    val raw = evalWebViewJs(view, CALIBRATE_VH_JS)?.trim('"')?.removeSuffix("px")?.toFloatOrNull()
    return raw != null && raw < 1f // na / 读失败 ⇒ 视为好设备（运行时兜底仍在，双向安全）
}

// 布局模式绊线断言：LP.height=WRAP_CONTENT 是 vh 塌 0 的已知唯一触发面且静默（可见侧照常，肉眼看不出）；
// 命中即报警带归属线索。⚠ 只报警不修（修在工厂显式 MATCH_PARENT，自动改写会掩盖调用方意图）。
internal fun assertNotWrapContentHeight(view: android.webkit.WebView, owner: String) {
    val lp = view.layoutParams ?: return
    if (lp.height == android.view.ViewGroup.LayoutParams.WRAP_CONTENT) {
        MineLog.e(
            TAG_VIEWPORT,
            "布局模式断言失败：WebView LP.height=WRAP_CONTENT（owner=$owner）⇒ " +
                "Chromium 将把排版视口高强制置 0、vh/vmin 全塌 0（症状=子元素视口单位尺寸归零，" +
                "如 max-height:min(430px,68vh) 的列表整块被 overflow 裁光）。" +
                "修 = 显式 layoutParams = MATCH_PARENT×MATCH_PARENT（见 createRichWebView）。",
        )
    }
}

// 视口契约日志标签（断言 + 校准共用）。
internal const val TAG_VIEWPORT = "RichViewport"
