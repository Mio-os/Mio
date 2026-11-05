package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

// 富内容本地资产映射：把卡片常用的 CDN URL（Tailwind/js-yaml/Font Awesome）在拦截器里映射到 APK 内资产，
// 卡片源码零改动、离线可用；未命中走原有网络策略。Google Fonts 刻意不本地化（回落系统字）。
// Tailwind 版本钉死 3.4.16，升级 = 换资产 + 同步 VENDOR_VERSION。
internal object RichContentAssetMap {

    // 壳页虚拟域（A 类 mermaid 壳 + 可信自写页）。
    const val SHELL_HOST = "appassets.androidplatform.net"
    const val SHELL_ORIGIN = "https://$SHELL_HOST"

    // 卡片虚拟域：AI 卡片 HTML 与本地资产都住这里；有效 https origin 使 localStorage 可用，
    // 且卡片与壳页存储隔离。卡片域能调桥（安全边界在命令白名单 + 无通用原生桥）。
    const val CARD_HOST = "cardassets.androidplatform.net"
    const val CARD_ORIGIN = "https://$CARD_HOST"

    // 卡片页虚拟路径（快照用）：与 CARD_PANEL_URL 同源异径——快照与激活共用同一 WebView 实例，
    // onPageFinished 按 URL 路由，两路径分开事件才可辨。
    const val CARD_URL = "$CARD_ORIGIN/card.html"

    // 卡片页虚拟路径（激活层用，与 CARD_URL 同源异径）。
    const val CARD_PANEL_URL = "$CARD_ORIGIN/card-panel.html"

    // 本地资产根（虚拟域下的相对路径，经 WebViewAssetLoader 供给）。
    const val ASSET_ROOT = "/assets/richcontent/vendor/"

    // 本地资产版本（换任一资产必同步）：进快照缓存键，防旧资产产物命中。
    const val VENDOR_VERSION = "vendor-tailwind3.4.16+jsyaml4.1.0+fa4.7.0"

    // CDN URL → 本地资产相对路径（相对 ASSET_ROOT），前缀匹配；返回 null = 未映射。
    // 只供钉死的版本，拒绝跨大版本冒充（宁缺勿假）。
    fun assetPathOf(url: String): String? = when {
        // Tailwind Play CDN：任何路径与查询串都归本地钉死版本（跨版本替代安全，卡片常引无版本号地址必须接住）。
        url.startsWith("https://cdn.tailwindcss.com") -> TAILWIND_JS
        url.startsWith("http://cdn.tailwindcss.com") -> TAILWIND_JS
        // js-yaml：只认钉死的 4.1.0 与大版本浮动形 js-yaml@4
        url.startsWith("https://cdn.jsdelivr.net/npm/js-yaml@4.1.0") -> JS_YAML_JS
        url.startsWith("https://cdn.jsdelivr.net/npm/js-yaml@4/") -> JS_YAML_JS
        url.startsWith("https://unpkg.com/js-yaml@4.1.0") -> JS_YAML_JS
        url.startsWith("https://unpkg.com/js-yaml@4/") -> JS_YAML_JS
        // Font Awesome 4.7.0：CSS + 字体（字体 URL 是 CSS 内的相对路径 `../fonts/...`）
        url.startsWith("https://cdn.jsdelivr.net/npm/font-awesome@4.7.0/css/") -> FA_CSS
        url.startsWith("https://cdn.jsdelivr.net/npm/font-awesome@4.7.0/fonts/") -> FA_FONT
        else -> null
    }

    // 是否属于「已知但刻意不本地化」的族（Google Fonts）——只为诊断日志可读，不改变拦截行为。
    fun isKnownUnmapped(url: String): Boolean =
        url.startsWith("https://fonts.googleapis.com") || url.startsWith("https://fonts.gstatic.com")

    // 卡片源码是否引用 Tailwind Play CDN ⇒ 快照前必须等它编译完成（运行时 JIT 异步编译，
    // 早截 = 无样式帧进缓存）。
    fun needsTailwindCompile(source: String): Boolean = source.contains("cdn.tailwindcss.com")

    // 本地资产的 MIME：WebViewAssetLoader 的扩展名猜表缺 woff2 等（兜底 text/plain 会被字体校验拒），
    // 本地供给必须自己给 MIME。
    fun mimeOfAsset(path: String): String {
        // 先剥查询串与锚点（CDN 常带 ?v= 与 #fragment），不依赖调用方已剥干净
        val clean = path.substringBefore('?').substringBefore('#')
        return when {
            clean.endsWith(".woff2") -> "font/woff2"
            clean.endsWith(".woff") -> "font/woff"
            clean.endsWith(".ttf") -> "font/ttf"
            clean.endsWith(".otf") -> "font/otf"
            clean.endsWith(".eot") -> "application/vnd.ms-fontobject"
            clean.endsWith(".css") -> "text/css"
            clean.endsWith(".js") -> "application/javascript"
            clean.endsWith(".mjs") -> "application/javascript"
            clean.endsWith(".json") -> "application/json"
            clean.endsWith(".svg") -> "image/svg+xml"
            clean.endsWith(".png") -> "image/png"
            clean.endsWith(".jpg") || clean.endsWith(".jpeg") -> "image/jpeg"
            clean.endsWith(".gif") -> "image/gif"
            clean.endsWith(".webp") -> "image/webp"
            clean.endsWith(".html") -> "text/html"
            clean.endsWith(".wasm") -> "application/wasm"
            // 兜底：不猜 text/plain；八位组流让浏览器按内容嗅探/明确失败
            else -> "application/octet-stream"
        }
    }

    private const val TAILWIND_JS = "tailwind-3.4.16.js"
    private const val JS_YAML_JS = "js-yaml-4.1.0.min.js"
    private const val FA_CSS = "css/font-awesome-4.7.0.min.css"
    private const val FA_FONT = "fonts/fontawesome-webfont.woff2"
}