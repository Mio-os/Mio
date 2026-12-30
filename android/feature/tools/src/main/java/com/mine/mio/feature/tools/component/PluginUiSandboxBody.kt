package com.mine.mio.feature.tools.component

import android.content.Intent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.validateHttpUrl
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.websandbox.SandboxBridgeDispatcher
import com.mine.mio.core.websandbox.SandboxBridgeException
import com.mine.mio.core.websandbox.SandboxBridgeMount
import com.mine.mio.core.websandbox.SandboxBridgeProtocol
import com.mine.mio.core.websandbox.SandboxNetworkPolicy
import com.mine.mio.core.websandbox.SandboxThemeCss
import com.mine.mio.core.websandbox.SandboxWebViewClient
import com.mine.mio.core.websandbox.SandboxWebViewContainer
import com.mine.mio.core.websandbox.createSandboxWebView
import com.mine.mio.core.websandbox.emptySandboxResponse
import com.mine.mio.core.websandbox.ensureViewportMeta
import com.mine.mio.core.websandbox.injectIntoHead
import com.mine.mio.core.websandbox.memoryHtmlResponse
import com.mine.mio.core.websandbox.releaseSandboxWebView
import com.mine.mio.core.websandbox.withMimeAndCors
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// 插件独立页 WebView 沙箱体：离线虚拟域资源拦截 + Mio 主题注入 + 单一 window.mioApp.invoke 桥转发 V8 沙箱。
@Composable
internal fun PluginUiSandboxBody(
    pluginId: String,
    entryPath: String,
    reloadNonce: Int,
    pluginManager: PluginStore,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colorScheme = MaterialTheme.styleColors.colorScheme
    val dark = LocalDarkMode.current
    val kit = LocalMioStyleKit.current
    val sharpGeometry = kit.shapes.isSharpGeometry
    val fontFamilyCss = kit.tokens.typography.cssFontFamily()
    val codeFontFamilyCss = kit.tokens.typography.cssCodeFontFamily()
    val borderWidthDp = kit.borders.hairline.value
    val host = remember(pluginId) { pluginSandboxHost(pluginId) }
    val origin = "https://$host"
    val themeTag = remember(colorScheme, dark, sharpGeometry, fontFamilyCss, codeFontFamilyCss, borderWidthDp) {
        SandboxThemeCss.styleTag(
            scheme = colorScheme,
            dark = dark,
            sharpGeometry = sharpGeometry,
            fontFamilyCss = fontFamilyCss,
            codeFontFamilyCss = codeFontFamilyCss,
            borderWidthDp = borderWidthDp,
        )
    }

    val mount = remember(pluginId, host) {
        val dispatcher = SandboxBridgeDispatcher().apply {
            register("invoke") { args ->
                val fn = (args["fn"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (fn.isEmpty()) {
                    throw SandboxBridgeException(SandboxBridgeProtocol.ErrorCode.BAD_ARGS, "缺少 fn 参数")
                }
                val callArgs = args["args"] as? JsonObject ?: JsonObject(emptyMap())
                try {
                    withContext(Dispatchers.IO) { pluginManager.invokeUiAction(pluginId, fn, callArgs) }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    MineLog.w("PluginUiBridge", "插件 UI 动作执行失败（plugin=$pluginId fn=$fn）：${e.message}")
                    throw SandboxBridgeException(
                        SandboxBridgeProtocol.ErrorCode.ENGINE_REJECTED,
                        e.message ?: e::class.simpleName ?: "invoke failed",
                    )
                }
            }
        }
        SandboxBridgeMount(scope = scope, dispatcher = dispatcher, allowedOriginRules = setOf(origin), logTag = "PluginUiBridge")
    }
    DisposableEffect(mount) { onDispose { mount.detach() } }

    SandboxWebViewContainer(
        key = Triple(pluginId, entryPath, reloadNonce),
        modifier = modifier,
        createWebView = { appContext, onCrashed ->
            val client = SandboxWebViewClient(
                virtualHosts = setOf(host),
                networkPolicy = SandboxNetworkPolicy.Offline,
                interceptRequest = { req -> interceptPluginAsset(req, host, pluginId, entryPath, themeTag, pluginManager) },
                openExternal = { uri ->
                    val raw = uri.toString()
                    val urlErr = validateHttpUrl(raw, "插件外链")
                    if (urlErr != null) {
                        MineLog.w("PluginUiClient", "拦截非法插件外链（$raw）：$urlErr")
                    } else {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure { e ->
                            MineLog.w("PluginUiClient", "打开插件外链失败（$raw）：${e.message}")
                        }
                    }
                },
                processGone = { onCrashed(); true },
                logTag = "PluginUiClient",
            )
            createSandboxWebView(appContext, client)
        },
        onBind = { view ->
            mount.attach(view)
            view.loadUrl("$origin/$entryPath")
        },
        onDispose = { view ->
            mount.detach(view)
            releaseSandboxWebView(view)
        },
    )
}

internal fun pluginSandboxHost(pluginId: String): String {
    val sanitized = pluginId.lowercase()
        .replace(Regex("[^a-z0-9-]"), "-")
        .trim('-')
        .ifEmpty { "id" }
        .take(40)
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(pluginId.toByteArray(Charsets.UTF_8))
    val suffix = buildString(8) {
        for (i in 0 until 4) {
            val v = digest[i].toInt() and 0xFF
            append("0123456789abcdef"[v ushr 4])
            append("0123456789abcdef"[v and 0x0F])
        }
    }
    return "plugin-$sanitized-$suffix.mio.local"
}

private fun interceptPluginAsset(
    request: WebResourceRequest,
    host: String,
    pluginId: String,
    entryPath: String,
    themeTag: String,
    pluginManager: PluginStore,
): WebResourceResponse? {
    if (request.url.scheme != "https" || !request.url.host.equals(host, ignoreCase = true)) return null
    val relPath = request.url.path?.trimStart('/').orEmpty().ifEmpty { entryPath }
    val file = pluginManager.resolveUiAsset(pluginId, relPath) ?: return emptySandboxResponse()
    if (relPath == entryPath || file.extension.equals("html", true) || file.extension.equals("htm", true)) {
        if (file.length() > MAX_PLUGIN_HTML_BYTES) {
            MineLog.w("PluginUiClient", "插件页面 HTML 超过 4MB 上限，已拒绝加载（$relPath）")
            return emptySandboxResponse()
        }
        val raw = runCatching { file.readText() }
            .onFailure { e -> MineLog.w("PluginUiClient", "读取插件页面 HTML 失败（$relPath）：${e.message}") }
            .getOrNull() ?: return emptySandboxResponse()
        val patched = injectIntoHead(ensureViewportMeta(raw), "$themeTag$PLUGIN_UI_BRIDGE_SHIM")
        return memoryHtmlResponse(patched)
    }
    val mime = guessPluginAssetMime(file)
    val stream = runCatching { file.inputStream() }
        .onFailure { e -> MineLog.w("PluginUiClient", "读取插件静态资源失败（$relPath）：${e.message}") }
        .getOrNull() ?: return emptySandboxResponse()
    return withMimeAndCors(mime, WebResourceResponse(mime, "utf-8", stream))
}

private fun guessPluginAssetMime(file: File): String = when (file.extension.lowercase()) {
    "js", "mjs" -> "application/javascript"
    "css" -> "text/css"
    "json" -> "application/json"
    "svg" -> "image/svg+xml"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "woff2" -> "font/woff2"
    "woff" -> "font/woff"
    "ttf" -> "font/ttf"
    else -> "application/octet-stream"
}

private const val MAX_PLUGIN_HTML_BYTES = 4L * 1024 * 1024

private const val PLUGIN_UI_BRIDGE_SHIM = """<script id="mio-plugin-bridge">(function(){
if(window.mioApp)return;
var pending={},seq=0;
function onMsg(ev){
  try{
    var d=JSON.parse(ev.data);
    if(!d||d.kind!=='bridge-reply'||!pending[d.reqId])return;
    var p=pending[d.reqId];delete pending[d.reqId];
    if(d.ok)p.resolve(d.result);else p.reject(new Error(d.error||d.code||'bridge error'));
  }catch(_){}
}
if(window.mioBridge){window.mioBridge.onmessage=onMsg;}
window.mioApp={
  invoke:function(fn,args){
    return new Promise(function(resolve,reject){
      if(!window.mioBridge){reject(new Error('mioBridge unavailable'));return;}
      var id='p_'+(++seq);
      pending[id]={resolve:resolve,reject:reject};
      window.mioBridge.postMessage(JSON.stringify({kind:'bridge-call',reqId:id,cmd:'invoke',args:{fn:String(fn||''),args:args||{}}}));
    });
  }
};
})();</script>"""
