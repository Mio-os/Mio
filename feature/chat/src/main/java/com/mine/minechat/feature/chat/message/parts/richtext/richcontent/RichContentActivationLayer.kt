package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.chat.R

/**
 * 富内容**激活层**（方案 §3.4 双层结构之全屏覆盖——全局唯一活 WebView）：
 * - 与后台渲染**共享同一实例**（争用时后台在飞任务即刻转失败、激活让位——M3 评估双实例）；
 * - A 类 = 快照 SVG 直载活渲染（缩放开：双指 + 内置缩放）；B 类 = 原文直载 + **外部浏览器钮**
 *   （复杂内容的逃逸口，§3.4 B 分支）；
 * - 顶栏 = 语言名 + 关闭；退出 = [RichContentHost.dismiss]（实例归还池子**不销毁**——销毁只发生在
 *   渲染进程崩溃/进程裁剪，D5）；**本层永不进滚动列表、列表永不依赖它存活**（挂 chat 根，唯一在席）。
 */
@Composable
internal fun RichContentActivationLayer(
    host: RichContentHost,
    modifier: Modifier = Modifier,
) {
    val activation by host.activation.collectAsStateWithLifecycle()
    val act = activation ?: return
    Dialog(
        onDismissRequest = host::dismiss,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = act.title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                Spacer(Modifier.weight(1f))
                if (act.html != null) {
                    // B 类分支钮（§3.4）：逃逸口——宿主直载渲染不了的复杂内容交系统浏览器
                    IconButton(onClick = host::openInExternalBrowser) {
                        Icon(
                            imageVector = AppIcons.Open_External,
                            contentDescription = stringResource(R.string.chat_rich_open_external),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                IconButton(onClick = host::dismiss) {
                    Icon(
                        imageVector = AppIcons.Close,
                        contentDescription = stringResource(R.string.chat_rich_close),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    factory = { host.acquireActivationWebView(act) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
