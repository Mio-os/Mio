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

// 共享 WebView 实例工厂：WebSettings 基线 = js 开、file/content 四关、LOAD_NO_CACHE、DomStorage 开、下载一律拒。
@SuppressLint("SetJavaScriptEnabled")
internal fun createRichWebView(
    appContext: Context,
    client: WebViewClientCompat,
): WebView {
    val view = WebView(appContext)
    // ⚠ wrap_content 布局模式下 Chromium 会把排版视口高强制置 0（vh/vmin 全解析成 0），必须显式 MATCH_PARENT；
    // Compose 的 fillMaxSize 只给测量约束不给子 View 的 LayoutParams，故须显式写 LP。
    view.layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    // 绊线：上面这行若被谁删掉/被 Compose 换掉语义，此处当场报警而不是静默塌 vh。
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
        // DomStorage 开：AI 交互页普遍用 localStorage 存状态（关 ⇒ SecurityError，初始化链死）；
        // 源 = 本地虚拟域内存直供不出网不落盘；卡片住独立卡片域与壳页存储隔离。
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

// 页内 console 汇点：只记错误与警告（console.log 会淹没日志），走 MineLog.w 落文件可取证。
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

// B 类激活层顶栏「外部浏览器打开」：源码落 cache 临时文件 → FileProvider content:// → 系统浏览器；失败不炸。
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
