package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import com.mine.minechat.core.model.log.MineLog
import kotlin.coroutines.resume

/**
 * 富内容 WebView 的**视口契约补齐**（2026-10-11 建 · **2026-10-15 根因改判**）：
 *
 * ## 根因（2026-10-15 真机 A/B 定罪，推翻原「设备级」结论）
 * 视口单位（`vh`/`vmin`…）在 Chromium 里按 **layoutSize** 解析，而 `innerHeight`/`clientHeight`/
 * `visualViewport` 跟的是**可见侧**——两者本是两套数。当 WebView 处于 **wrap_content 布局模式**时，
 * Chromium 把**排版视口高强制置 0**（防「vh 依赖视口、视口依赖内容高」死循环），于是两数分叉：
 * `vh=0` 而 `innerHeight=764` 照常。**触发面是子 View 的 `LayoutParams`，不是 MeasureSpec**
 * （A/B 实证：两种 LP 下 `heightMode` 同为 EXACTLY，`vh` 却一个 0 一个正常）。
 *
 * 真机证据（同一份卡片文档、同一台 RMX3823 / WebView 153.0.8010.36）：
 * | LP | `vh` | `vmin` | `bodyH` | 面板里的 `.option-list{max-height:min(430px,68vh)}` |
 * |---|---|---|---|---|
 * | `-2x-2`（Compose 默认 WRAP_CONTENT） | **0px** | 0px | 764px（被钉出来） | 0 高 ⇒ 三条选项被裁光 |
 * | `-1x-1`（显式 MATCH_PARENT） | **764.667px** | 360px | 361.958px（自然） | 172px ⇒ 正常显示 |
 *
 * **所以「坏设备」不是设备级、而是布局级**：离屏快照路手动 `measure(EXACTLY)` 且 LP 非 wrap_content
 * ⇒ 从来就没坏过（同机同页 `jsHeight=362` 一切正常）。**根治 = 工厂侧显式 `MATCH_PARENT`**
 * （见 [createRichWebView]），本文件的两剂随之降格为**真·异常兜底**。
 *
 * ## 两剂（保留：只在探测到 vh 真坏时才动手）
 * 1. [ensureViewportMeta]——投递前补 viewport meta（AI 页常缺；自带则原样尊重）；
 * 2. [REPAIR_VH_JS]——装载后**直接探 vh 通道**，`vh<1 或 body 高<24` 且视口正常 ⇒ 用可信
 *    `innerHeight` 钉 body 高 + resize 跟随；**健康页零触碰**（并把实测 vh/bodyH 打进日志，
 *    这样「到底还有没有别的机型真坏」是可观测的，不靠猜）。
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
 * **首帧即居中**的供源侧钉高（2026-10-11 第五轮建；**2026-10-15 起只在 vh 真坏时才会被调用**）：
 * 由 [calibrateVhChannel] 判定（每进程一次）后，在供源时把 body 高度以 CSS px 钉进 `<head>`
 * （视图高/密度），首帧绘制即正确——运行时兜底（[REPAIR_VH_JS]）降格为双保险，消除「首帧钉顶 →
 * 兜底回中」的闪跳。resize 由注入脚本同步更新样式文本。
 *
 * ⚠ 2026-10-15 改判后：工厂侧已显式 `MATCH_PARENT` 根治（见 [createRichWebView]），本剂正常情况下
 * **不再触发**；保留它是给「真有别的布局路径踩到 vh=0」兜底，且校准结果进日志可观测。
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


/**
 * vh 契约兜底修复脚本（见文件 KDoc）。
 *
 * **2026-10-15 判据改判**：旧版只看 `body` 计算高（`h<24`）——那是**间接代理**，且 body 常被
 * 上一条钉高掩盖（真机实证：`vh=0` 时 `bodyH` 仍是 764px ⇒ 旧判据根本不会触发，选项列表照塌）。
 * 新版**直接探 vh 通道**（插隔离 `100vh` 元素读计算高）：
 *  - `vh < 1`（真坏）且 `innerHeight > 200` ⇒ 钉 body 高 + resize 跟随，返回 `repaired:…`；
 *  - 健康 ⇒ 零触碰，返回 `ok:vh=…`（**实测值进日志** ⇒ 「还有没有别的机型真坏」可观测，不靠猜）。
 */
internal const val REPAIR_VH_JS = "(function(){" +
    "var d=document.createElement('div');" +
    "d.style.cssText='position:absolute;left:0;top:0;width:10px;height:100vh';" +
    "document.body.appendChild(d);var vh=parseFloat(getComputedStyle(d).height)||0;d.remove();" +
    "var h=parseFloat(getComputedStyle(document.body).height)||0;" +
    "if(vh<1&&innerHeight>200){var f=function(){document.body.style.setProperty('height'," +
    "innerHeight+'px','important');};f();addEventListener('resize',f);" +
    "return 'repaired:vh='+vh+' bodyH='+h;}" +
    "return 'ok:vh='+vh+' bodyH='+h;})()"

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

/** vh 通道校准（每进程一次）：当前文档插隔离 100vh 元素读计算高；坏 ⇒ 供源侧钉高。
 *  ⚠ 2026-10-15 起本判据**只应在真·异常布局路径**上为 true（工厂侧已显式 MATCH_PARENT 根治）。 */
internal suspend fun calibrateVhChannel(view: android.webkit.WebView): Boolean {
    val raw = evalWebViewJs(view, CALIBRATE_VH_JS)?.trim('"')?.removeSuffix("px")?.toFloatOrNull()
    return raw != null && raw < 1f // na / 读失败 ⇒ 视为好设备（运行时兜底仍在，双向安全）
}

/**
 * **布局模式断言**（2026-10-15 立）：WebView 的 `LayoutParams.height` 若是 `WRAP_CONTENT`，
 * Chromium 会启用「排版视口高强制置 0」⇒ `vh`/`vmin` 全塌 0（[RichViewportContract] 文件 KDoc 全档）。
 * 这是**已知唯一触发面**，且是静默的（`innerHeight` 等可见侧照常正常，肉眼与常规探针都看不出）。
 *
 * 故在此设**绊线**：命中即报警并带上归属线索。放在契约唯一住处 + 工厂创建期调用，
 * 将来任何人新写 WebView（或 Compose 换默认 LP 语义）踩回来时，日志第一现场就能定罪，
 * 不必再走一遍 A/B 取证。
 *
 * ⚠ 只报警不修：修在工厂（显式 MATCH_PARENT）；这里若自动改写 LP 会掩盖真实调用方的意图。
 */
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

/** 视口契约日志标签（断言 + 校准共用；探针结案后本标签仍有断言在用）。 */
internal const val TAG_VIEWPORT = "RichViewport"

