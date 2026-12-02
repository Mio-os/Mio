package com.mine.mio.core.tools.local.google

import android.content.Context
import android.webkit.CookieManager
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.tools.local.webgrab.GrabOutcome
import com.mine.mio.core.tools.local.webgrab.WebGrabEngine
import com.mine.mio.core.tools.local.webgrab.WebPageFetcher
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Android 端谷歌工具组装配薄壳：注入离屏 WebView 抓取引擎、CookieManager 预植 SOCS 与 Lens WebView 上传器，
// 其余搜索/缓存/解析/R2 中转/自动取会话图片逻辑全部复用 core:tools 共享实现。
fun googleTools(
    context: Context,
    bases: List<File>,
    media: MediaRepository? = null,
    messages: MessageRepository? = null,
): List<Tool> {
    val appContext = context.applicationContext
    val engine = lazy { WebGrabEngine(appContext, "") }
    val deps = object : GooglePlatformDeps {
        override fun fetcher(): WebPageFetcher = engine.value

        override suspend fun plantConsentCookie() {
            withContext(Dispatchers.Main.immediate) {
                runCatching {
                    CookieManager.getInstance().setCookie(
                        "https://google.com/",
                        GooglePlatformDeps.SOCS_COOKIE_HEADER,
                    )
                }
            }
        }

        override suspend fun uploadLensImage(imageBytes: ByteArray): GrabOutcome =
            GoogleLensUploader.uploadAndExtract(appContext, imageBytes)
    }
    return googleTools(deps = deps, bases = bases, media = media, messages = messages)
}
