package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.MioDialog
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.mioControls
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.R

// 富内容激活层：全局唯一活 WebView 的全屏覆盖，与后台渲染共享实例。
// A 类 = 快照 SVG 直载活渲染；B 类 = 原文直载。左上退出是唯一退出口，右上常驻分享/刷新；
// 手势返回 = 页内历史回退，退出不走手势。
@Composable
internal fun RichContentActivationLayer(
    host: RichContentHost,
    modifier: Modifier = Modifier,
) {
    val activation by host.activation.collectAsStateWithLifecycle()
    val live by host.activationLiveState.collectAsStateWithLifecycle()
    val act = activation ?: return
    MioDialog(
        onDismissRequest = host::activationBack, // 手势返回 = 页内回退；无历史吞掉（退出只认左上钮）
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            // 富内容页铺满整窗（含状态栏 / 导航栏区）：让位只做在悬浮钮上，不做在容器上。
            decorFitsSystemWindows = false,
        ),
    ) {
        val canvasColor = LocalSurfaceEngine.current.pageCanvasColor()
        Box(
            modifier = modifier
                .fillMaxSize()
                .surface(
                    pageCanvasSurface(canvasColor),
                    RectangleShape,
                ),
        ) {
            AndroidView(
                factory = { host.acquireActivationWebView() }, // 只换父；装载等布局落定（见下方效果）
                modifier = Modifier.fillMaxSize(),
            )
            // 失败保护面：失败/超时 = 错误文案 + 重试圆片
            if (live is RichActivationLiveState.Failed) {
                ActivationFailedFace(host::retryActivation)
            }
            // 装载时机 = 首帧布局之后（视图拿到真实尺寸，初始视口才正确）
            LaunchedEffect(act) { host.awaitActivationLayoutAndLoad(act) }
            // 左上：退出（唯一退出口）—— 让位只在此层做：钮避开状态栏图标
            FloatingChip(
                icon = MioIconKey.Close,
                contentDescription = stringResource(R.string.chat_rich_close),
                onClick = host::dismiss,
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(MaterialTheme.mioSpacing.s),
            )
            // 右上：分享（HTML）/ 刷新
            Row(
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(MaterialTheme.mioSpacing.s),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
            ) {
                if (act.html != null) {
                    FloatingChip(
                        icon = MioIconKey.OpenExternal,
                        contentDescription = stringResource(R.string.chat_rich_open_external),
                        onClick = host::openInExternalBrowser,
                    )
                }
                FloatingChip(
                    icon = MioIconKey.Refresh,
                    contentDescription = stringResource(R.string.chat_rich_refresh),
                    onClick = host::refreshActivation,
                )
            }
        }
    }
}

// 失败保护面：装载失败/超时 = 错误文案 + 重试圆片（重试 = reload 重走就绪链）。
@Composable
private fun ActivationFailedFace(retry: () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.chat_rich_live_failed),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.textColors.secondary,
        )
        Spacer(Modifier.size(MaterialTheme.mioSpacing.m))
        FloatingChip(
            icon = MioIconKey.Refresh,
            contentDescription = stringResource(R.string.chat_rich_retry),
            onClick = retry,
        )
    }
}

// 常驻悬浮圆片钮：走 SurfaceSlot.Pill 表面槽 + 24dp 图标。
@Composable
private fun FloatingChip(
    icon: MioIconKey,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val chipShape = MaterialTheme.mioShapes.pill
    val chipStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Pill, null)
    Icon(
        imageVector = LocalMioIconPack.current.resolve(icon),
        contentDescription = contentDescription,
        tint = MaterialTheme.styleColors.colorScheme.onSurface,
        modifier = modifier
            .size(MaterialTheme.mioControls.heightLg)
            .surface(chipStyle, chipShape, hazeState = null)
            .clip(chipShape)
            .clickable(onClick = onClick)
            .padding(MaterialTheme.mioSpacing.s),
    )
}
