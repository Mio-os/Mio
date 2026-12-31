package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import android.content.Context
import android.content.Intent
import android.webkit.WebView
import androidx.core.content.FileProvider
import androidx.webkit.WebViewClientCompat
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.websandbox.SandboxWebViewConfig
import com.mine.mio.core.websandbox.createSandboxWebView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// 聊天富内容 WebView 实例薄包装：安全基线、独立 MioSandbox Profile 与 MATCH_PARENT 视口契约统一走 core:websandbox。
internal fun createRichWebView(
    appContext: Context,
    client: WebViewClientCompat,
): WebView = createSandboxWebView(
    appContext = appContext,
    client = client,
    config = SandboxWebViewConfig(consoleLogTag = "RichConsole"),
)

// B 类激活层顶栏「外部浏览器打开」：源码落 cache 临时文件 → FileProvider content:// → 系统浏览器；失败不炸。
internal fun openHtmlInExternalBrowser(appContext: Context, scope: CoroutineScope, dirName: String, source: String) {
    scope.launch {
        runSuspendCatching {
            val file = withContext(Dispatchers.IO) {
                val dir = File(appContext.cacheDir, dirName).apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() } // 只留最新一枚（可再生派生，≤512KB）
                File(dir, "rich-external.html").apply { writeText(source) }
            }
            val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
            appContext.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "text/html")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) // 非活动语境起栈要求
            })
        }.onFailure { MineLog.w("RichContentHost", "外部浏览器打开失败：${it.message}", it) }
    }
}
