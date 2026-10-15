package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.core.content.FileProvider
import androidx.webkit.WebViewClientCompat
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 共享 WebView 实例工厂（2026-10-11 自 [RichContentHost] 拆出守 300 硬门；行为零变）：
 * WebSettings 基线 = js 开、file/content 四关、`LOAD_NO_CACHE`、DomStorage 开、缩放开、下载一律拒。
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun createRichWebView(
    appContext: Context,
    client: WebViewClientCompat,
): WebView {
    val view = WebView(appContext)
    // **2026-10-15 修「激活层 vh=0 致选项列表塌 0」**（真机实证 + 外部评审对齐）：Chromium Android
    // WebView 在 **wrap_content 布局模式**下会把**排版视口高强制置 0**（AwLayoutSizer 的
    // forceZeroLayoutHeight；防「vh 依赖视口、视口依赖内容高」死循环）⇒ `100vh`/`vmin` 全解析成 0，
    // 而 `innerHeight`/`clientHeight`/`visualViewport`（可见侧）照常正常——两数分叉即本病的签名。
    // 受害面：任何**子元素**上的视口单位（激活层样例 `.option-list{max-height:min(430px,68vh)}`
    // ⇒ 列表 0 高、overflow 裁光三条选项；body 的 100vh 早被 pinBodyHeightAtSource 钉住故看不出）。
    // 修 = **显式给 MATCH_PARENT**：AwContents 的 `isLayoutParamsHeightWrapContent()` 不再成立 ⇒
    // 强制零高布局模式不启用 ⇒ 视口单位恢复真实值。离屏快照路（手动 measure EXACTLY）本就不经此
    // 分支，零回归。
    // ⚠ 必须显式写 LP：Compose 的 `Modifier.fillMaxSize()` 只给**测量约束**，不给子 View 的
    // `LayoutParams`（`AndroidViewHolder.obtainMeasureSpec` 只读 lpDim 决定 spec）——两者是两回事。
    view.layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    // 绊线（2026-10-15）：上面这行若被谁删掉/被 Compose 换掉语义，此处当场报警而不是静默塌 vh。
    assertNotWrapContentHeight(view, owner = "createRichWebView")
    view.settings.apply {
        javaScriptEnabled = true // A 壳基线（JS 开；D10 基线：能力面四关 + 无缓存）
        allowFileAccess = false
        allowContentAccess = false
        @Suppress("DEPRECATION") // 老开关档口径照关（部分 WebView 版本仍读）
        allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        allowUniversalAccessFromFileURLs = false
        cacheMode = WebSettings.LOAD_NO_CACHE
        // DomStorage 开（2026-10-11 修订，D10 原口径「关」）：AI 交互页普遍用 localStorage 存
        // 状态/初始化（关 ⇒ 首次访问即抛 SecurityError，页内脚本整条初始化链死——标签点不动真机
        // 实证）。源 = 本地虚拟域内存直供（壳域/卡片域，不出网不落盘，http 全拦）⇒ 无外泄面；
        // 渲染会话同实例同域亦无污染面。**2026-10-12 P0**：卡片改住独立卡片域 ⇒ 与壳页存储隔离
        // （域隔离 storage，非路径隔离——同域不同路径仍共用一个 localStorage）。
        domStorageEnabled = true
        setSupportZoom(true) // 激活层双指缩放（A 类）
        builtInZoomControls = true
        displayZoomControls = false
    }
    view.webViewClient = client
    view.webChromeClient = richConsoleClient()
    view.setDownloadListener(DownloadListener { _, _, _, _, _ -> }) // 下载一律拒（无 listener 默认行为不可控）
    return view
}

/**
 * **页内 console 汇点**（2026-10-12 P0 诊断补齐）：卡片 JS 的报错与资源加载失败此前**完全不可见**——
 * 宿主未建 `WebChromeClient`，页内 `console.error` 与浏览器自身的字体/资源告警都不进任何日志。
 *
 * 实证教训（2026-10-12）：Font Awesome 字体因 MIME 被判 `text/plain` 而被 Chromium 拒收，**786 个图标
 * 全退化成叉框**，而**日志里一行都没有**——只能靠肉眼发现。补上本汇点后同类问题可被取证。
 *
 * 只记**错误与警告**（`console.log` 会淹没日志：卡片常打大量调试输出）；走 `MineLog.w`（房规：
 * 只用 w/e）⇒ 落文件汇点，`adb pull` 可取。
 */
private fun richConsoleClient(): WebChromeClient = object : WebChromeClient() {
    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
        val level = message.messageLevel()
        if (level == ConsoleMessage.MessageLevel.ERROR || level == ConsoleMessage.MessageLevel.WARNING) {
            MineLog.w(
                "RichConsole",
                "${level.toString().lowercase()} @${message.sourceId()}:${message.lineNumber()} ${message.message()}",
            )
        }
        return true // 已消费（不再走系统默认回显）
    }
}

/**
 * B 类激活层顶栏「外部浏览器打开」（2026-10-11 自宿主拆出；行为零变）：源码落 cache 临时文件 →
 * FileProvider content:// → 系统浏览器。失败不炸（日志）。
 */
internal fun openHtmlInExternalBrowser(appContext: Context, scope: CoroutineScope, dirName: String, source: String) {
    scope.launch {
        val file = withContext(Dispatchers.IO) {
            val dir = File(appContext.cacheDir, dirName).apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() } // 只留最新一枚（可再生派生，≤512KB）
            File(dir, "rich-external.html").apply { writeText(source) }
        }
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
        runCatching {
            appContext.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "text/html")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) // 非活动语境起栈要求
            })
        }.onFailure { MineLog.w("RichContentHost", "外部浏览器打开失败：${it.message}") }
    }
}
