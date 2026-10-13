package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlin.coroutines.resume

/**
 * 富内容 WebView 的**视口契约补齐**（2026-10-11 真机实证收口）：
 *
 * 病相：AI 生成页普遍 `body{height:100vh}` 垂直居中；Chromium WebView 下视口单位通道坏——
 * `clientHeight` / `visualViewport.height` / `screen.height` 全正常，而 `100vh` 与
 * `html,body{height:100%}`（ICB 百分比链）**同算 0** ⇒ body 盒高 0、flex 居中钉顶、上半截出窗
 * 被裁（真机探针：`ch=765 vv=764.67 cbh="0px"`；全新实例亦然 ⇒ 非实例史污染）。真浏览器自补
 * 契约无此病 ⇒ 用户对照「浏览器居中、App 内钉顶」。
 *
 * 两剂（激活层与快照渲染同用）：
 * 1. [ensureViewportMeta]——投递前补 viewport meta（AI 页常缺；自带则原样尊重）；
 * 2. [REPAIR_VH_JS]——装载后坏页判定（body 计算高≈0 且视口正常）⇒ 用可信 `innerHeight`
 *    像素钉 body 高 + resize 跟随；正常页零触碰。
 */

/** 无 viewport meta 的 AI 页补契约；自带则原样返回。 */
internal fun ensureViewportMeta(html: String): String =
    if (html.contains("name=\"viewport\"", ignoreCase = true) || html.contains("name='viewport'", ignoreCase = true)) {
        html
    } else {
        injectIntoHead(html, "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
    }

/** 注入片段插到 `<head>` 开标签后（无 head 则前置）；供 meta / 钉高样式共用。 */
internal fun injectIntoHead(html: String, inject: String): String {
    val headIdx = html.indexOf("<head", ignoreCase = true)
    if (headIdx < 0) return inject + html
    val close = html.indexOf('>', headIdx)
    return html.substring(0, close + 1) + inject + html.substring(close + 1)
}

/**
 * **首帧即居中**的供源侧钉高（2026-10-11 第五轮）：vh 通道坏是**设备级**的（该 WebView 所有页
 * 同坏）⇒ 每进程校准一次（[CALIBRATE_VH_JS]），坏设备在供源时把 body 高度以 CSS px 钉进
 * `<head>`（视图高/密度），首帧绘制即正确——运行时 400ms 兜底（[REPAIR_VH_JS]）降格为双保险，
 * 消除「首帧钉顶 → 兜底回中」的闪跳。resize 由注入脚本同步更新样式文本。
 */
internal fun pinBodyHeightAtSource(html: String, cssHeightPx: Int): String =
    injectIntoHead(
        html,
        "<style id=\"mc-vh-pin\">body{height:${cssHeightPx}px!important}</style>" +
            "<script>addEventListener('resize',function(){var s=document.getElementById('mc-vh-pin');" +
            "if(s){s.textContent='body{height:'+innerHeight+'px!important}';}});</script>",
    )

/** 校准探针：当前文档插隔离 `100vh` 元素读计算高；`<1px` = 通道坏。无 body 返回 `na`。 */
internal const val CALIBRATE_VH_JS = "(function(){if(!document.body)return 'na';var d=document.createElement('div');" +
    "d.style.cssText='position:absolute;left:0;top:0;width:10px;height:100vh';document.body.appendChild(d);" +
    "var h=getComputedStyle(d).height;d.remove();return h;})()"


/** vh 契约兜底修复脚本（见文件 KDoc）；返回诊断串 `ok:<高>` / `repaired:<原高>`。 */
internal const val REPAIR_VH_JS = "(function(){var h=parseFloat(getComputedStyle(document.body).height)||0;" +
    "if(h<24&&innerHeight>200){var f=function(){document.body.style.setProperty('height'," +
    "innerHeight+'px','important');};f();addEventListener('resize',f);return 'repaired:'+h;}" +
    "return 'ok:'+h;})()"

/**
 * TODO(debug) 视口通道**隔离电池**（结案后移除）：分辨坏在哪条通道——
 * `vh`/`vw`/`vmin` 单位解析、定高父级下的百分比、fixed 包含块（ICB 通道）、body 现状。
 * 健康预期：vh≈视口高、vw≈视口宽、vmin≈min、pctDef=100px、fixedPct≈视口高。
 */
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

/** evaluateJavascript 挂起包装（主线程；2026-10-11 自宿主迁入——契约校准/兜底同文件收口）。 */
internal suspend fun evalWebViewJs(view: android.webkit.WebView, script: String): String? =
    kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        view.evaluateJavascript(script) { cont.resume(it) }
    }

/** 设备级 vh 通道校准（每进程一次）：当前文档插隔离 100vh 元素读计算高；坏 ⇒ 供源侧钉高。 */
internal suspend fun calibrateVhChannel(view: android.webkit.WebView): Boolean {
    val raw = evalWebViewJs(view, CALIBRATE_VH_JS)?.trim('"')?.removeSuffix("px")?.toFloatOrNull()
    return raw != null && raw < 1f // na / 读失败 ⇒ 视为好设备（运行时兜底仍在，双向安全）
}

