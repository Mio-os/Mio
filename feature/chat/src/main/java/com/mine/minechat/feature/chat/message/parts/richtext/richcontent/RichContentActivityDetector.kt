package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * 富内容**活性检测器**（方案 §3.1 判据表，D2/D14）：三档路由的判据源——
 * **任一探针命中 ⇒ 脏**（路由 ③ WebView：JS 全开·快照+激活）；**全干净 ⇒ 净**（路由 ② 原生子集渲染器）；
 * [RichContentActivity.externalDependencies] = 净档的**标记**而非路由判据（B 类网络默认关 ⇒ 外链
 * 字体/样式回落系统字——「回落提示」用，不改变 ② 路由）。
 *
 * 探针（判据表逐条，命中理由进 [RichContentActivity.reasons]）：
 *  - `<script>`（含空 src——定义性证据，SVG 内嵌 script 同样命中）；
 *  - `on*` 事件属性：属性名全词匹配 `on[a-z]+`（onclick 本身就是 JS）；
 *  - `javascript:` 链接：href/src/action/formaction 值剥空白后大小写不敏感前缀判（实体编码变体
 *    由 jsoup 归一后天然覆盖——HTML5 解析器解码属性值里的字符引用）；
 *  - 数据输入控件：input/textarea/select/option/form + `button[type=submit]`（交互二分法的
 *    「数据输入」侧：值只有 JS/桥能消费，无 JS 的输入框 = 死胡同 UI）；
 *  - 媒体与嵌套：video/audio/embed/object/iframe/canvas（iframe = 嵌套不可信文档、canvas = JS 画布）；
 *  - 外链依赖（仅标记）：`<link rel~=stylesheet href>` / `<style>` 内容 `@import` / `url(http·https·协议相对)`。
 *
 * **误判代价不对称（判据宁紧勿松的理由）**：误脏 = 多走一次 WebView（渲染仍正确，只损性能）；
 * 误净 = ② 原生把交互物渲染成惰性 UI（无 JS 执行面，非安全问题）⇒ `on[a-z]+` 全词匹配这类
 * 「疑似即脏」口径是刻意的。`button` 缺省 type 在 HTML 语义里等同 submit，但本判据按方案表
 * **字面口径**只认显式 `type=submit`——裸 button 当装饰钮（真表单必带 script/on*，兜得住）。
 *
 * 纯函数零状态、零 Android 依赖；调用方负责线程（协调器在 Default 上跑）。输入 = 围栏块**原始**
 * 源码（未经正文管线的 HtmlStyleExtractor 摘取——style 内容必须扫得到）。
 */
object RichContentActivityDetector {

    private val DATA_INPUT_TAGS = setOf("input", "textarea", "select", "option", "form")
    private val MEDIA_TAGS = setOf("video", "audio", "embed", "object", "iframe", "canvas")
    private val URL_ATTRS = setOf("href", "src", "action", "formaction")
    private val EVENT_ATTR = Regex("on[a-z]+")
    private val STYLE_IMPORT = Regex("@import", RegexOption.IGNORE_CASE)
    private val EXTERNAL_CSS_URL = Regex("""url\(\s*['"]?\s*(?:https?:)?//""", RegexOption.IGNORE_CASE)

    fun detect(html: String): RichContentActivity {
        val document: Document = runCatching { Jsoup.parse(html) }
            .getOrElse { return RichContentActivity(dirty = true, reasons = setOf(RichActivityReason.Unparseable)) }

        val reasons = mutableSetOf<RichActivityReason>()
        var external = false
        for (element in document.allElements) {
            val tag = element.tagName()
            when {
                tag == "script" -> reasons += RichActivityReason.Script
                tag in DATA_INPUT_TAGS -> reasons += RichActivityReason.DataInput
                tag == "button" && element.attr("type").trim().equals("submit", ignoreCase = true) ->
                    reasons += RichActivityReason.DataInput
                tag in MEDIA_TAGS -> reasons += RichActivityReason.MediaEmbed
                tag == "link" && element.hasAttr("href") &&
                    element.attr("rel").lowercase().contains("stylesheet") -> external = true
            }
            for (attr in element.attributes()) {
                val key = attr.key.lowercase()
                if (EVENT_ATTR.matches(key)) reasons += RichActivityReason.EventAttribute
                if (key in URL_ATTRS) {
                    val value = attr.value.filterNot { it.isWhitespace() }.lowercase()
                    if (value.startsWith("javascript:")) reasons += RichActivityReason.JavascriptUrl
                }
            }
        }
        for (style in document.select("style")) {
            val css = style.data()
            if (STYLE_IMPORT.containsMatchIn(css) || EXTERNAL_CSS_URL.containsMatchIn(css)) external = true
        }
        return RichContentActivity(dirty = reasons.isNotEmpty(), reasons = reasons, externalDependencies = external)
    }
}

/** 命中理由（探针 → 枚举一一对应）；[Unparseable] = jsoup 解析兜底失败（理论不可达，保守按脏处理）。 */
enum class RichActivityReason { Script, EventAttribute, JavascriptUrl, DataInput, MediaEmbed, Unparseable }

/** 检测结论：[dirty] ⇒ 路由 ③；净 + [externalDependencies] ⇒ 仍路由 ②（带网络关回落提示）。 */
data class RichContentActivity(
    val dirty: Boolean,
    val reasons: Set<RichActivityReason> = emptySet(),
    val externalDependencies: Boolean = false,
) {
    companion object {
        val CLEAN = RichContentActivity(dirty = false)
    }
}
