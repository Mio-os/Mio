package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

/**
 * **富内容本地资产映射**（2026-10-12 P0 施工，用户裁决 + GPT 复核；台账 #9 富内容渲染）。
 *
 * ## 为什么需要它
 * AI 卡片（ST 状态栏一类）惯用 CDN 引 Tailwind Play CDN、js-yaml、Font Awesome、Google Fonts。
 * 本端 WebView 的网络契约（D10）= **非本地域的 http(s) 子资源一律空响应拦死** ⇒ 依赖链断裂：
 * 实测样本 `F:\test-mc.html` 中 `jsyaml.load` 抛 ReferenceError ⇒ `DOMContentLoaded` 回调中断 ⇒
 * 卡片只剩静态骨架文字（各角色数值、选项列表全空）。**拦网络本身是对的**（不可信 JS 是需求本体，
 * 见 D10），缺的是「本地供米」这一层。
 *
 * ## 做法 = 拦截器映射，不重写源码
 * 在 `shouldInterceptRequest` 里把已知 CDN URL 映射到 APK 内资产（[assetPathOf]），**卡片源码一字不改**。
 * 三条理由（优于 HTML 源码重写）：
 *  1. **源码零污染** ⇒ 复制 / 导出 / 「外部浏览器打开」拿到的都是原文（重写会让导出件失效）；
 *  2. **覆盖动态注入** ⇒ 卡片 JS 用 `document.createElement` 插的 CDN 地址同样被拦到并本地供给；
 *  3. **可回落** ⇒ 未命中映射时仍可走原有网络策略（将来 P2 外网授权），重写做不到。
 *
 * ## 资产（`assets/richcontent/vendor/`，随 APK 打包，离线可用）
 * | CDN | 本地资产 | 体积 |
 * |---|---|---|
 * | `cdn.tailwindcss.com` | `tailwind-3.4.16.js`（Play CDN JIT，**版本钉死**） | 441 KB |
 * | `cdn.jsdelivr.net/npm/js-yaml@4.1.0` | `js-yaml-4.1.0.min.js` | 39 KB |
 * | `cdn.jsdelivr.net/npm/font-awesome@4.7.0` | `css/font-awesome-4.7.0.min.css` + `fonts/fontawesome-webfont.woff2` | 106 KB |
 *
 * ⚠ **Google Fonts 未本地化**（实测 108 分片共 1.4 MB，其中中文 ZCOOL 独占 993 KB；用户裁决不做）：
 * 其请求照旧空响应 ⇒ 字体回落系统字（观感略变、内容与样式不受影响）。**不静默假装成功**。
 *
 * ⚠ **Tailwind 版本钉死 3.4.16**：Play CDN 无版本锁时官方会漂移；本地化即锁版本。升级 = 换资产 +
 * 同步 [VENDOR_VERSION]（缓存键联动，见 RichContentHost.MERMAID_RENDERER_VERSION 同款纪律）。
 *
 * ⚠ **许可证**：Tailwind MIT / js-yaml MIT / Font Awesome 4.7.0（CSS MIT + 字体 SIL OFL 1.1）——
 * 随包二进制登记义务见 `design/claude/ops.md` §3 与 `feature/chat/NOTICE.md`。
 */
internal object RichContentAssetMap {

    /** 壳页虚拟域（A 类 mermaid 壳 + 可信自写页；历史域，保持不变）。 */
    const val SHELL_HOST = "appassets.androidplatform.net"
    const val SHELL_ORIGIN = "https://$SHELL_HOST"

    /**
     * **卡片虚拟域**（2026-10-12 P0 新增，与壳域**不同源**）：AI 卡片 HTML 与本地资产都住这里。
     * 两条收益：
     *  1. **有效 https origin** ⇒ 卡片页拿到真 origin，`localStorage` 可用（`about:blank` 是 opaque
     *     origin，`setItem` 抛 SecurityError ⇒ 卡片初始化链断、内容全空——实测样本 L183 即此）；
     *  2. **存储隔离** ⇒ 卡片与壳页不共用一个 localStorage（origin 隔离）；卡片之间同域共享
     *     （⚠ 同域**不能**靠路径隔离 storage，见待实测项）。
     *
     * ⚠ **桥可达性是有意保留的**：本端卡片**必须**能调桥（MVU 变量面板靠它读写变量）——桥的
     * origin 白名单 = 壳域 + 卡片域。安全边界不在域，而在**命令白名单**（RichBridgeDispatcher
     * 6 条 MVU 命令）+ **无通用原生桥**（从不使用 `addJavascriptInterface`）。
     */
    const val CARD_HOST = "cardassets.androidplatform.net"
    const val CARD_ORIGIN = "https://$CARD_HOST"

    /**
     * 卡片页虚拟路径（**快照用**）：内存直供卡片 HTML，经 [CARD_ORIGIN] 真源 ⇒ storage 可用。
     *
     * ⚠ **与 [CARD_PANEL_URL] 必须分开两条路径**（2026-10-12 P0 修正）：快照与激活**共用同一个
     * WebView 实例**（D4），而 `onPageFinished` 是**按 URL 字符串**路由的——若两条路都叫同一 URL，
     * 快照引擎的「等页完成」挂起会被**激活页的** commit 唤醒（反之亦然）⇒ 快照可能量到/截到另一份
     * 文档。两路径**同源**（storage 照样共享，正是我们要的：快照与激活同域，主题状态延续），
     * 仅路径不同 ⇒ 事件可辨。
     */
    const val CARD_URL = "$CARD_ORIGIN/card.html"

    /** 卡片页虚拟路径（**激活层用**，与 [CARD_URL] 同源异径——见其 KDoc 的路由可辨理由）。 */
    const val CARD_PANEL_URL = "$CARD_ORIGIN/card-panel.html"

    /** 本地资产根（虚拟域下的相对路径，经 WebViewAssetLoader 供给）。 */
    const val ASSET_ROOT = "/assets/richcontent/vendor/"

    /**
     * 本地资产版本（**换任一资产必同步**）：进快照缓存键，防旧资产产物命中。
     * 与 RichContentHost.MERMAID_RENDERER_VERSION 同款纪律。
     */
    const val VENDOR_VERSION = "vendor-tailwind3.4.16+jsyaml4.1.0+fa4.7.0"

    /**
     * CDN URL → 本地资产相对路径（相对 [ASSET_ROOT]）。**前缀匹配**（CDN 常带 `?v=` 与路径尾段变体）。
     * 返回 null = 未映射（走原有网络策略）。
     *
     * ⚠ **只供钉死的那一个版本，拒绝跨大版本冒充**（宁缺勿假）：js-yaml 3.x 与 4.x 的 API 不同
     * （3.x 用 `safeLoad`，4.x 用 `load`），若把 3.x 请求静默换成 4.1.0，卡片可能以另一种方式坏掉、
     * 且坏得无声。故 3.x 未映射 ⇒ 照旧拦死 + 诊断日志（用户看得见是缺资产，而不是莫名失败）。
     */
    fun assetPathOf(url: String): String? = when {
        // Tailwind Play CDN：任何路径与查询串（含 `/3.4.16`）都归本地钉死版本。Play CDN 的**跨版本
        // 替代是安全的**：它只是「把 class 编译成 CSS」的编译器，产物由 class 决定，与版本号弱相关；
        // 且卡片通常引无版本号的 `cdn.tailwindcss.com`（官方本身就是滚动最新），必须接住。
        url.startsWith("https://cdn.tailwindcss.com") -> TAILWIND_JS
        url.startsWith("http://cdn.tailwindcss.com") -> TAILWIND_JS
        // js-yaml：只认钉死的 4.1.0 与大版本浮动形 `js-yaml@4`（同大版本内 API 兼容）
        url.startsWith("https://cdn.jsdelivr.net/npm/js-yaml@4.1.0") -> JS_YAML_JS
        url.startsWith("https://cdn.jsdelivr.net/npm/js-yaml@4/") -> JS_YAML_JS
        url.startsWith("https://unpkg.com/js-yaml@4.1.0") -> JS_YAML_JS
        url.startsWith("https://unpkg.com/js-yaml@4/") -> JS_YAML_JS
        // Font Awesome 4.7.0：CSS + 字体（字体 URL 是 CSS 内的相对路径 `../fonts/...`）
        url.startsWith("https://cdn.jsdelivr.net/npm/font-awesome@4.7.0/css/") -> FA_CSS
        url.startsWith("https://cdn.jsdelivr.net/npm/font-awesome@4.7.0/fonts/") -> FA_FONT
        else -> null
    }

    /**
     * 该 URL 是否属于「已知但**刻意不本地化**」的族（Google Fonts）——**只为诊断可读**：
     * 日志里能区分「我们没备这个资产」与「这是个陌生外链」，不改变拦截行为。
     */
    fun isKnownUnmapped(url: String): Boolean =
        url.startsWith("https://fonts.googleapis.com") || url.startsWith("https://fonts.gstatic.com")

    /**
     * 卡片源码是否引用了 Tailwind Play CDN ⇒ **快照前必须等它编译完成**（2026-10-12 P0 就绪信号）。
     * 判据必要性：Tailwind Play CDN 是**运行时 JIT**（`MutationObserver` 持续扫描 DOM 并注入
     * style 元素），编译**异步**于页面加载 ⇒ 只等 `readyState`、双帧、像素稳定都**不能**证明编译已完；
     * 早截 = 无样式帧进缓存（且 Tailwind 会改布局，编译前量高必然错）。
     */
    fun needsTailwindCompile(source: String): Boolean = source.contains("cdn.tailwindcss.com")

    /**
     * **本地资产的 MIME**（2026-10-12 P0 修：**不能靠 WebViewAssetLoader 猜**）。
     *
     * 为什么必须自己给：`WebViewAssetLoader` 内部走 `MimeUtil.getMimeFromFileName` →
     * `URLConnection.guessContentTypeFromName` + 硬编码兜底表；真机实测该表**有 `woff`、没有
     * `woff2`**（`ttf`/`otf`/`eot` 同样没有），且设备无 `/system/etc/content-types.properties`
     * ⇒ 猜不出时**兜底返回 `text/plain`**。Chromium 对 `@font-face` 校验 MIME，`text/plain` 的
     * 字体**被拒**：Font Awesome 的 786 个图标全部退化成「缺字形方框」（真机症状，2026-10-12 用户报告）。
     *
     * ⚠ 这正是「眼见的图标叉框」根因——**CSS 到了（`:before` 生效故有占位框）、字体没到**。
     * 教训：**本地供给要自己对 MIME 负责**，别把扩展名判定交给一张我们控制不了、且会静默降级的表。
     */
    fun mimeOfAsset(path: String): String {
        // 先剥查询串与锚点（CDN 常带 `?v=4.7.0`；Font Awesome 的 `#fontawesomeregular`）——**不依赖
        // 调用方已经剥干净**，否则 `.woff2?v=4.7.0` 会认不出而落兜底（本函数只有一处兜底风险，双保险）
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
            // 兜底：**不猜 text/plain**（那正是本 bug 的形态）；八位组流让浏览器按内容嗅探/明确失败
            else -> "application/octet-stream"
        }
    }

    private const val TAILWIND_JS = "tailwind-3.4.16.js"
    private const val JS_YAML_JS = "js-yaml-4.1.0.min.js"
    private const val FA_CSS = "css/font-awesome-4.7.0.min.css"
    private const val FA_FONT = "fonts/fontawesome-webfont.woff2"
}