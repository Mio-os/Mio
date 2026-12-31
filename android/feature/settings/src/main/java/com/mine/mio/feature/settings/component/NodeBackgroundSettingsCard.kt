package com.mine.mio.feature.settings.component

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.model.NodeBackground
import com.mine.mio.core.model.NodeBackgroundSlot
import kotlin.math.roundToInt
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.MioChip
import com.mine.mio.core.designsystem.component.MioSlider
import com.mine.mio.core.designsystem.component.MioOutlinedButton
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.theme.mioSpacing

private val WallpaperPreviewHeight = 160.dp

// 背景来源切换组：跟随当前节点（云端双槽同步） vs 仅本机覆盖（保留手机相册与实况照片）
@Composable
internal fun BackgroundSourcePolicyGroup(
    followNode: Boolean,
    onToggleFollowNode: (Boolean) -> Unit,
) {
    CardGroup(title = { Text("背景来源") }) {
        item(
            headlineContent = { Text("跟随当前节点背景") },
            supportingContent = {
                Text(
                    if (followNode) {
                        "与当前连接的云端/桌面节点同步，关闭后可改用本机相册与实况照片"
                    } else {
                        "当前仅使用本机覆盖背景（互不影响云端）"
                    },
                )
            },
            trailingContent = {
                MioSwitch(checked = followNode, onCheckedChange = onToggleFollowNode)
            },
        )
    }
}

// 节点云端双槽壁纸管理卡（纯色/渐变/双槽壁纸三态切换 + 互补回退 + 防抖透明度 + 锁屏页展示开关）
@Composable
internal fun NodeBackgroundSettingsGroup(
    nodeBg: NodeBackground,
    onSelectMode: (String) -> Unit,
    onUploadSlot: (NodeBackgroundSlot) -> Unit,
    onDeleteSlot: (NodeBackgroundSlot) -> Unit,
    onOpacityChange: (Float) -> Unit,
    onToggleLockScreen: (Boolean) -> Unit,
) {
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var draftOpacity by remember(nodeBg.imageOpacity) {
        mutableFloatStateOf(nodeBg.imageOpacity.coerceIn(0.1f, 1f))
    }

    CardGroup(title = { Text("云端节点背景") }) {
        item(
            headlineContent = { Text("云端背景模式") },
            supportingContent = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
                ) {
                    listOf(
                        NodeBackground.MODE_SOLID to "纯色/默认",
                        NodeBackground.MODE_GRADIENT to "动态渐变",
                        NodeBackground.MODE_IMAGE to "双槽壁纸",
                    ).forEach { (mode, label) ->
                        MioChip(
                            selected = nodeBg.mode == mode,
                            onClick = { onSelectMode(mode) },
                            label = { Text(label) },
                        )
                    }
                }
            },
        )
        item(
            headlineContent = { Text("横屏壁纸（桌面 / 宽屏）") },
            supportingContent = {
                Text(
                    when {
                        nodeBg.hasLandscape -> "云端已托管，电脑与横屏优先加载"
                        nodeBg.hasPortrait -> "暂无（自动复用竖屏槽）"
                        else -> "暂无"
                    },
                )
            },
            trailingContent = {
                Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs)) {
                    MioOutlinedButton(onClick = { onUploadSlot(NodeBackgroundSlot.LANDSCAPE) }) {
                        Text(if (nodeBg.hasLandscape) "更换" else "上传")
                    }
                    if (nodeBg.hasLandscape) {
                        MioTextButton(onClick = { onDeleteSlot(NodeBackgroundSlot.LANDSCAPE) }) {
                            Text("清除")
                        }
                    }
                }
            },
        )
        item(
            headlineContent = { Text("竖屏壁纸（手机 / 竖屏）") },
            supportingContent = {
                Text(
                    when {
                        nodeBg.hasPortrait -> "云端已托管，手机与竖屏优先加载"
                        nodeBg.hasLandscape -> "暂无（自动复用横屏槽）"
                        else -> "暂无"
                    },
                )
            },
            trailingContent = {
                Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs)) {
                    MioOutlinedButton(onClick = { onUploadSlot(NodeBackgroundSlot.PORTRAIT) }) {
                        Text(if (nodeBg.hasPortrait) "更换" else "上传")
                    }
                    if (nodeBg.hasPortrait) {
                        MioTextButton(onClick = { onDeleteSlot(NodeBackgroundSlot.PORTRAIT) }) {
                            Text("清除")
                        }
                    }
                }
            },
        )
        item(
            headlineContent = { Text("允许在 Web 锁屏页展示") },
            supportingContent = { Text("开启后未登录网页锁屏即显示云端壁纸（受服务端 --hide-lock-profile 约束）") },
            trailingContent = {
                MioSwitch(checked = nodeBg.showOnLockScreen, onCheckedChange = onToggleLockScreen)
            },
        )
    }

    val previewPath = nodeBg.resolvedImagePath(isLandscape)
    if (nodeBg.mode == NodeBackground.MODE_IMAGE && previewPath.isNotBlank()) {
        Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
            AsyncImage(
                model = previewPath,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(WallpaperPreviewHeight)
                    .clip(MaterialTheme.mioShapes.shapeFor(MaterialTheme.mioShapes.groupOuterCorner)),
            )
            CardGroup {
                item(
                    headlineContent = { Text("云端背景不透明度") },
                    supportingContent = { Text("${(draftOpacity * 100).roundToInt()}%") },
                    trailingContent = {
                        MioSlider(
                            value = draftOpacity,
                            onValueChange = { draftOpacity = it },
                            onValueChangeFinished = { onOpacityChange(draftOpacity) },
                            valueRange = 0.1f..1f,
                            modifier = Modifier.fillMaxWidth(0.45f),
                        )
                    },
                )
            }
        }
    }
}
