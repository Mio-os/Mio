package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.chat.R

// 富内容激活层：全局唯一活 WebView 的全屏覆盖，与后台渲染共享实例。
// A 类 = 快照 SVG 直载活渲染；B 类 = 原文直载。左上退出是唯一退出口，右上常驻分享/定格/刷新；
// 手势返回 = 页内历史回退，退出不走手势。
@Composable
internal fun RichContentActivationLayer(
    host: RichContentHost,
    modifier: Modifier = Modifier,
) {
    val activation by host.activation.collectAsStateWithLifecycle()
    val live by host.activationLiveState.collectAsStateWithLifecycle()
    val act = activation ?: return
    Dialog(
        onDismissRequest = host::activationBack, // 手势返回 = 页内回退；无历史吞掉（退出只认左上钮）
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.statusBars), // 系统状态栏让位：页面顶 = 状态栏底边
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
            // 左上：退出（唯一退出口）
            FloatingChip(
                icon = AppIcons.Close,
                contentDescription = stringResource(R.string.chat_rich_close),
                onClick = host::dismiss,
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
            )
            // 右上：分享（B 类）/ 定格（B 类）/ 刷新
            Row(
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (act.html != null) {
                    FloatingChip(
                        icon = AppIcons.Open_External,
                        contentDescription = stringResource(R.string.chat_rich_open_external),
                        onClick = host::openInExternalBrowser,
                    )
                    // 定格键：抓当前 DOM（剥 script）重渲覆盖卡片快照；成功即收层。
                    FloatingChip(
                        icon = AppIcons.Composer_Camera,
                        contentDescription = stringResource(R.string.chat_rich_freeze),
                        onClick = host::freezeActivation,
                    )
                }
                FloatingChip(
                    icon = AppIcons.Refresh,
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
        Spacer(Modifier.size(12.dp))
        FloatingChip(
            icon = AppIcons.Refresh,
            contentDescription = stringResource(R.string.chat_rich_retry),
            onClick = retry,
        )
    }
}

// 常驻悬浮圆片钮：半透明蒙版 + 24dp 图标。
@Composable
private fun FloatingChip(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.background.copy(alpha = CHIP_MASK_ALPHA))
            .clickable(onClick = onClick)
            .padding(8.dp),
    )
}

// 蒙版不透明度：透见底部页面、又保有悬浮层次感。
private const val CHIP_MASK_ALPHA = 0.55f
