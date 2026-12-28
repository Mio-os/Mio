package com.mine.mio.feature.chat.message.parts

import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mine.mio.core.designsystem.component.MioCircularProgressIndicator
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.tool.McpAppResource
import com.mine.mio.core.model.validateHttpUrl
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.websandbox.SandboxMessageMount
import com.mine.mio.core.websandbox.SandboxNetworkPolicy
import com.mine.mio.core.websandbox.SandboxThemeCss
import com.mine.mio.core.websandbox.SandboxWebViewClient
import com.mine.mio.core.websandbox.SandboxWebViewContainer
import com.mine.mio.core.websandbox.createSandboxWebView
import com.mine.mio.core.websandbox.ensureViewportMeta
import com.mine.mio.core.websandbox.injectIntoHead
import com.mine.mio.core.websandbox.memoryHtmlResponse
import com.mine.mio.core.websandbox.releaseSandboxWebView
import com.mine.mio.feature.chat.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.koin.compose.koinInject
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MioButton

private const val MCP_APP_DIALOG_TAG = "McpAppDialog"
private val DialogIconSize = 20.dp

private sealed interface McpAppLoadState {
    data object Loading : McpAppLoadState
    data class Ready(val server: McpServer, val resource: McpAppResource) : McpAppLoadState
    data class Error(val message: String) : McpAppLoadState
}

// MCP Apps 全屏沙箱弹窗：按资源 URI 拉取 ui:// HTML，按 _meta.ui.csp 精确放行域名，并跑 JSON-RPC 2.0 双向桥。
@Composable
internal fun McpAppFullscreenDialog(
    part: ChatMessagePart.McpApp,
    onDismiss: () -> Unit,
    serverRepo: McpServerRepository = koinInject<com.mine.mio.core.domain.api.MioApi>().tools.mcpServers,
    registry: McpToolRegistry = koinInject<com.mine.mio.core.domain.api.MioApi>().tools.mcpToolRegistry,
) {
    if (!LocalNavForeground.current) return
    var reloadNonce by remember(part.serverId, part.resourceUri) { mutableIntStateOf(0) }
    var loadState by remember(part.serverId, part.resourceUri, reloadNonce) {
        mutableStateOf<McpAppLoadState>(McpAppLoadState.Loading)
    }

    LaunchedEffect(part.serverId, part.resourceUri, reloadNonce) {
        loadState = McpAppLoadState.Loading
        loadState = try {
            withContext(Dispatchers.IO) {
                val server = serverRepo.getById(part.serverId)
                when {
                    server == null -> McpAppLoadState.Error("未找到对应的 MCP 服务器")
                    !server.enabled -> McpAppLoadState.Error("对应的 MCP 服务器已禁用")
                    else -> McpAppLoadState.Ready(server, registry.readResource(server, part.resourceUri))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w(MCP_APP_DIALOG_TAG, "加载 MCP App 资源失败: serverId=${part.serverId}, uri=${part.resourceUri}", e)
            McpAppLoadState.Error(e.message?.takeIf(String::isNotBlank) ?: "加载应用资源失败")
        }
    }

    val iconPack = LocalMioIconPack.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = part.title.ifBlank { part.toolName },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        MioIconButton(onClick = onDismiss) {
                            Icon(iconPack.resolve(MioIconKey.Close), contentDescription = stringResource(R.string.chat_mcp_app_close), modifier = Modifier.size(DialogIconSize))
                        }
                    },
                    actions = {
                        MioIconButton(onClick = { reloadNonce++ }) {
                            Icon(iconPack.resolve(MioIconKey.Refresh), contentDescription = stringResource(R.string.chat_mcp_app_reload), modifier = Modifier.size(DialogIconSize))
                        }
                    },
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding(),
            ) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when (val state = loadState) {
                        McpAppLoadState.Loading -> MioCircularProgressIndicator()
                        is McpAppLoadState.Error -> Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
                            modifier = Modifier.padding(Dimens.spacingL),
                        ) {
                            Text(state.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            MioButton(onClick = { reloadNonce++ }) { Text(stringResource(R.string.chat_mcp_app_retry)) }
                        }
                        is McpAppLoadState.Ready -> McpAppSandboxSurface(
                            part = part,
                            server = state.server,
                            resource = state.resource,
                            reloadNonce = reloadNonce,
                            registry = registry,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun McpAppSandboxSurface(
    part: ChatMessagePart.McpApp,
    server: McpServer,
    resource: McpAppResource,
    reloadNonce: Int,
    registry: McpToolRegistry,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colorScheme = MaterialTheme.colorScheme
    val dark = LocalDarkMode.current
    val cssVars = remember(colorScheme) { SandboxThemeCss.variables(colorScheme) }
    val themeTag = remember(colorScheme, dark) { SandboxThemeCss.styleTag(colorScheme, dark) }
    val hostHtml = remember { McpAppProtocol.buildHostShellHtml() }
    val guestHtml = remember(resource.html, themeTag) { injectIntoHead(ensureViewportMeta(resource.html), themeTag) }
    val allowedHosts = remember(resource.connectDomains, resource.resourceDomains) {
        resource.connectDomains + resource.resourceDomains
    }

    val openUrl: (String) -> Unit = remember(context) {
        { url ->
            val err = validateHttpUrl(url, "外链地址")
            if (err != null) {
                MineLog.w(MCP_APP_DIALOG_TAG, "拦截非法的 MCP App 外链: $err")
            } else {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    MineLog.w(MCP_APP_DIALOG_TAG, "打开 MCP App 外链失败: $url", e)
                }
            }
        }
    }

    val mount = remember(part, server.id, reloadNonce) {
        val callbacks = object : McpAppProtocol.Callbacks {
            override suspend fun onCallTool(name: String, arguments: JsonObject): JsonElement =
                withContext(Dispatchers.IO) { registry.callAppTool(server, name, arguments) }

            override fun onOpenLink(url: String) = openUrl(url)
        }
        val hostContext = McpAppProtocol.HostContext(dark = dark, cssVariables = cssVars)
        SandboxMessageMount(
            objectName = McpAppProtocol.BRIDGE_OBJECT,
            allowedOriginRules = setOf(McpAppProtocol.HOST_ORIGIN),
            logTag = "McpAppBridge",
            onMessage = { text, _, isMainFrame, reply ->
                if (!isMainFrame) {
                    MineLog.w(MCP_APP_DIALOG_TAG, "拦截来自非主帧的 MCP App 桥接消息")
                    return@SandboxMessageMount
                }
                scope.launch {
                    try {
                        val replies = McpAppProtocol.handleMessage(text, part, hostContext, callbacks)
                        replies.forEach(reply)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MineLog.w(MCP_APP_DIALOG_TAG, "处理 MCP App 桥接消息失败", e)
                    }
                }
            },
        )
    }
    DisposableEffect(mount) { onDispose { mount.detach() } }

    SandboxWebViewContainer(
        key = Triple(part.resourceUri, reloadNonce, resource.html.hashCode()),
        syncThemeCss = false,
        modifier = modifier,
        createWebView = { appContext, onCrashed ->
            val client = SandboxWebViewClient(
                virtualHosts = setOf(McpAppProtocol.HOST_DOMAIN, McpAppProtocol.GUEST_DOMAIN),
                networkPolicy = if (allowedHosts.isEmpty()) SandboxNetworkPolicy.AllowAllExternal else SandboxNetworkPolicy.AllowHttpsHosts(allowedHosts),
                interceptRequest = { req -> interceptMcpAppRequest(req, hostHtml, guestHtml) },
                openExternal = { uri -> openUrl(uri.toString()) },
                processGone = { onCrashed(); true },
                logTag = "McpAppClient",
            )
            createSandboxWebView(appContext, client)
        },
        onBind = { view ->
            mount.attach(view)
            view.loadUrl(McpAppProtocol.HOST_URL)
        },
        onDispose = { view ->
            mount.detach(view)
            releaseSandboxWebView(view)
        },
    )
}

private fun interceptMcpAppRequest(
    request: WebResourceRequest,
    hostHtml: String,
    guestHtml: String,
): WebResourceResponse? {
    if (request.url.scheme != "https") return null
    return when {
        request.url.host.equals(McpAppProtocol.HOST_DOMAIN, ignoreCase = true) -> memoryHtmlResponse(hostHtml)
        request.url.host.equals(McpAppProtocol.GUEST_DOMAIN, ignoreCase = true) -> memoryHtmlResponse(guestHtml)
        else -> null
    }
}
