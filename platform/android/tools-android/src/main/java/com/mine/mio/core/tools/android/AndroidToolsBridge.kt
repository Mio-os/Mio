package com.mine.mio.core.tools.android

import android.content.Context
import android.webkit.CookieManager
import com.mine.mio.core.tools.local.google.GoogleLensUploader
import com.mine.mio.core.tools.local.google.GooglePlatformDeps
import com.mine.mio.core.tools.local.webgrab.GrabFormat
import com.mine.mio.core.tools.local.webgrab.GrabOutcome
import com.mine.mio.core.tools.local.webgrab.WebGrabEngine
import com.mine.mio.core.tools.local.webgrab.WebGrabTextPipeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 供 Android 嵌入式 Rust 桥接调用的离屏 WebView 抓取与 Google Lens 上传公开入口（复用同一把 SHARED_GATE 串行闸）。
 */
object AndroidToolsBridge {

    @Volatile
    private var cachedEngine: WebGrabEngine? = null

    private fun engine(context: Context): WebGrabEngine {
        cachedEngine?.let { return it }
        return synchronized(this) {
            cachedEngine ?: WebGrabEngine(
                appContext = context.applicationContext,
                turndownJs = WebGrabTextPipeline.loadTurndown(),
            ).also { cachedEngine = it }
        }
    }

    suspend fun fetchPage(context: Context, url: String, format: String): Result<String> {
        if (url.contains("google.", ignoreCase = true)) {
            withContext(Dispatchers.Main.immediate) {
                runCatching {
                    CookieManager.getInstance().setCookie(
                        "https://google.com/",
                        GooglePlatformDeps.SOCS_COOKIE_HEADER,
                    )
                }
            }
        }
        val grabFormat = when (format.trim().lowercase()) {
            "html" -> GrabFormat.HTML
            "text" -> GrabFormat.TEXT
            else -> GrabFormat.MARKDOWN
        }
        return when (val out = engine(context).grab(url, grabFormat)) {
            is GrabOutcome.Ok -> Result.success(out.text)
            is GrabOutcome.Fail -> Result.failure(IllegalStateException(out.message))
        }
    }

    suspend fun uploadGoogleLens(context: Context, imageBytes: ByteArray): Result<String> =
        when (val out = GoogleLensUploader.uploadAndExtract(context.applicationContext, imageBytes)) {
            is GrabOutcome.Ok -> Result.success(out.text)
            is GrabOutcome.Fail -> Result.failure(IllegalStateException(out.message))
        }
}
