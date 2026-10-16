package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.webkit.WebView
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

/**
 * 定格键的 **DOM 摄取**（快照一屏化与手动定格 方案 §3.3）：
 *
 * ## 「恰好跑一遍」原则（D3）——为什么必须剥 `<script>`
 * 自动快照 = 脚本从干净源码**跑一遍**后定格初始状态；定格 = 用户在**已经跑过一遍**的页面上按键。
 * 脚本的劳动成果（选项节点/高亮/结果文本）已烙进 DOM——序列化它们 = 「给做好的菜拍照」；
 * 但把 script 一起带走再喂引擎 = **第二遍跑**：重复追加（计数器 ×2）、状态重置（init 又跑）、
 * 重新随机（骰子再掷）三赌全输。剥掉的只是「将来再干活的能力」，产物分毫不动。
 *
 * ## 实现要点
 * - **克隆序列化，零活页副作用**：`cloneNode(true)` 后在克隆上摘 script ⇒ 失败路径（超帽/eval 空）
 *   活页原样保留（外观与交互都不死）；活页摘 script 的做法会让「定格失败」顺手杀死页面交互。
 * - **doctype 跟随**：`outerHTML` 不含 `<!DOCTYPE html>`；原页有则补（标准模式保持——缺 doctype
 *   会掉 quirks 模式、排版突变）、原页没有则不补（quirks 页保持 quirks）。
 * - **痕迹清扫**：摘我们注入的 vh 兜底痕迹（`#mc-vh-pin` 钉高样式）——那是一次性修复产物，不该
 *   被烙进定格帧。
 * - [decodeEvalJson]：`evaluateJavascript` 回传是 **JSON 编码串**（换行/引号/非 ASCII 都转义过），
 *   `trim('"')` 对真实 HTML 必错；用 kotlinx.serialization 解码（org.json 在 JVM 单测是 stub）。
 *
 * 序列化天生带不走的三样（方案 §5 知情项，接受）：canvas 像素、`blob:` 图片、iframe 内部文档。
 */
internal object RichFreezeCapture {

    /**
     * 活页执行（主线程挂起，一次 eval 往返）：克隆 documentElement → 摘 `#mc-vh-pin` → 摘全部
     * `<script>` → doctype 跟随 + `outerHTML` 序列化返回。
     */
    internal const val FREEZE_CAPTURE_JS = "(function(){" +
        "var c=document.documentElement.cloneNode(true);" +
        "var p=c.querySelector('#mc-vh-pin');if(p)p.remove();" +
        "var s=c.querySelectorAll('script');for(var i=0;i<s.length;i++)s[i].remove();" +
        "return (document.doctype?'<!DOCTYPE html>':'')+c.outerHTML;})()"

    /**
     * 抓取活页当前 DOM。null = eval 失败/空回传 ⇒ 调用方按定格失败处理（旧快照保留，D7）。
     * 活页零突变（克隆路）：调用语义 = 定格成功即收层，即便如此失败路径也无需善后。
     */
    suspend fun captureLiveDocument(view: WebView): String? {
        val raw = evalWebViewJs(view, FREEZE_CAPTURE_JS) ?: return null
        return decodeEvalJson(raw)?.takeIf { it.isNotBlank() }
    }
}

/**
 * `evaluateJavascript` 回传值解码：JSON 编码串 → 文本。`null` 字面量 / 非字符串值（数字/对象）/
 * 解码失败 / 空入参 ⇒ null（调用方按无产物处理）。纯 JVM 可测。
 */
internal fun decodeEvalJson(raw: String?): String? = runCatching {
    (Json.parseToJsonElement(raw ?: return null) as? JsonPrimitive)?.takeIf { it.isString }?.content
}.getOrNull()
