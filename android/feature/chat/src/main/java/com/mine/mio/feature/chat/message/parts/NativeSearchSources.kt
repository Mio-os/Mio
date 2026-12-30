package com.mine.mio.feature.chat.message.parts

import androidx.compose.animation.animateContentSize

import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioSpring
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.core.model.WebCitation
import com.mine.mio.core.model.log.MineLog

private val SuggestionsHeight = 72.dp

@Composable
internal fun NativeSearchSources(snapshot: NativeSearchReport) {
    val displayed = remember { arrayOfNulls<NativeSearchReport>(1) }
    val hasGrounding = snapshot.channel == NativeWebSearch.GEMINI && (snapshot.answer.isNotEmpty() || snapshot.suggestionsHtml != null)
    SideEffect { if (hasGrounding) displayed[0] = snapshot }
    val report = if (!hasGrounding && snapshot.used && snapshot.channel == NativeWebSearch.GEMINI) {
        displayed[0] ?: snapshot
    } else snapshot
    val shapes = LocalMioStyleKit.current.shapes
    val boxShape = shapes.shapeFor(shapes.mediumCorner)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset), boxShape),
    ) {
        Column(Modifier.fillMaxWidth().animateContentSize(mioSpring()).padding(Dimens.spacingM), verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
            val status = report.error ?: when {
                report.running -> if (report.channel == NativeWebSearch.GEMINI) "正在生成" else "正在搜索"
                report.channel == NativeWebSearch.GEMINI && report.used && report.answer.isEmpty() -> "此轮联网回答仅在生成时显示"
                !report.used -> "此回复未报告搜索来源"
                report.citations.isEmpty() -> "已搜索，未返回引用"
                else -> "搜索来源"
            }
            if (report.answer.isNotEmpty()) Text(report.answer, style = MaterialTheme.typography.bodyMedium)
            val querySuffix = report.queries.take(3).joinToString(" · ").takeIf(String::isNotBlank)
            val header = buildString {
                append(report.channel.label)
                append(" · ")
                append(status)
                if (querySuffix != null) {
                    append(" · ")
                    append(querySuffix)
                }
            }
            Text(header, style = MaterialTheme.typography.labelMedium)
            val linkColor = MaterialTheme.styleColors.colorScheme.primary
            val uniqueCitations = remember(report.citations) {
                report.citations.distinctBy { it.url to it.quote }
            }
            uniqueCitations.forEach { source ->
                key(source.url, source.quote) {
                    Text(
                        text = buildAnnotatedString {
                            withLink(
                                LinkAnnotation.Url(source.url, TextLinkStyles(
                                    style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                                )),
                            ) { append(source.title) }
                            source.quote?.takeIf(String::isNotBlank)?.let { append("\n"); append(it) }
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            report.suggestionsHtml?.let { html -> SearchSuggestions(html) }
        }
    }
}

@Composable
private fun SearchSuggestions(html: String) {
    val uriHandler = LocalUriHandler.current
    AndroidView(
        modifier = Modifier.fillMaxWidth().heightIn(min = SuggestionsHeight, max = SuggestionsHeight),
        factory = { context ->
            WebView(context).apply {
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url
                        if (request.isForMainFrame && request.hasGesture() && url.scheme == "https" &&
                            url.host in setOf("google.com", "www.google.com")
                        ) {
                            runCatching { uriHandler.openUri(url.toString()) }
                        }
                        return true
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
                        MineLog.w("NativeSearch", "搜索建议 WebView 渲染进程退出（didCrash=${detail?.didCrash() == true}）")
                        (view.parent as? ViewGroup)?.removeView(view)
                        view.destroy()
                        return true
                    }
                }
            }
        },
        update = { webView ->
            if (webView.tag != html) {
                webView.tag = html
                webView.loadDataWithBaseURL(
                    "https://www.google.com",
                    """
                        <!doctype html><meta name="viewport" content="width=device-width, initial-scale=1">
                        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; img-src data:">
                        $html
                    """.trimIndent(),
                    "text/html",
                    "UTF-8",
                    null,
                )
            }
        },
        onRelease = WebView::destroy,
    )
}

@Preview
@Composable
private fun NativeSearchSourcesPreview() {
    MioTheme {
        NativeSearchSources(NativeSearchReport(NativeWebSearch.OPENAI, true, listOf(WebCitation("https://example.com", "示例来源"))))
    }
}
