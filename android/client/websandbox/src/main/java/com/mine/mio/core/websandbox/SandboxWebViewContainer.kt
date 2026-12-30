package com.mine.mio.core.websandbox

import android.content.Context
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.viewinterop.AndroidView
import com.mine.mio.core.designsystem.component.MioButton
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

// 通用沙箱 WebView Compose 容器壳：负责按生命周期创建/释放受控 WebView、热同步 Mio 主题 CSS 变量，
// 并在渲染进程崩溃时提供可读兜底与一键重载；具体业务加载与桥命令绑定由调用方经回调注入。
@Composable
fun SandboxWebViewContainer(
    key: Any,
    createWebView: (appContext: Context, onCrashed: () -> Unit) -> WebView,
    onBind: (WebView) -> Unit,
    onDispose: (WebView) -> Unit = ::releaseSandboxWebView,
    syncThemeCss: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val appContext = LocalContext.current.applicationContext
    val colorScheme = MaterialTheme.styleColors.colorScheme
    val dark = LocalDarkMode.current
    val kit = LocalMioStyleKit.current
    val sharpGeometry = kit.shapes.isSharpGeometry
    val fontFamilyCss = kit.tokens.typography.cssFontFamily()
    val codeFontFamilyCss = kit.tokens.typography.cssCodeFontFamily()
    val borderWidthDp = kit.borders.hairline.value
    var reloadNonce by remember(key) { mutableIntStateOf(0) }
    var crashed by remember(key) { mutableStateOf(false) }

    if (crashed) {
        SandboxCrashFallback(
            onReload = {
                crashed = false
                reloadNonce++
            },
            modifier = modifier,
        )
        return
    }

    val webView = remember(key, reloadNonce) {
        createWebView(appContext) { crashed = true }.also { view ->
            view.layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            onBind(view)
        }
    }

    DisposableEffect(webView) {
        onDispose { onDispose(webView) }
    }

    if (syncThemeCss) {
        LaunchedEffect(webView, colorScheme, dark, sharpGeometry, fontFamilyCss, codeFontFamilyCss, borderWidthDp) {
            webView.evaluateJavascript(
                SandboxThemeCss.applyScript(
                    scheme = colorScheme,
                    dark = dark,
                    sharpGeometry = sharpGeometry,
                    fontFamilyCss = fontFamilyCss,
                    codeFontFamilyCss = codeFontFamilyCss,
                    borderWidthDp = borderWidthDp,
                ),
                null,
            )
        }
    }

    androidx.compose.runtime.key(webView) {
        AndroidView(
            factory = {
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView
            },
            modifier = modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun SandboxCrashFallback(
    onReload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val canvasColor = LocalSurfaceEngine.current.pageCanvasColor()
    Box(
        modifier = modifier
            .fillMaxSize()
            .surface(pageCanvasSurface(canvasColor), RectangleShape),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.onBackground) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("页面渲染已中断", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(Dimens.spacingM))
                MioButton(onClick = onReload) {
                    Text("重新加载")
                }
            }
        }
    }
}

@Preview
@Composable
private fun SandboxCrashFallbackPreview() {
    MioTheme {
        SandboxCrashFallback(onReload = {})
    }
}
