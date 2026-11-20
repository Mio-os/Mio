package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.style.SurfaceStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.background.BackgroundCenterPillSlot
import com.mine.minechat.feature.chat.composer.ChatSessionConfigAction
import com.mine.minechat.feature.chat.composer.ComposerBindings
import dev.chrisbanes.haze.HazeState

// 悬浮顶栏私有尺寸：圆底盘直径 / 内图标 / 左右边距 / 距状态栏下沿呼吸 / 一体胶囊高与圆角
private val topBarCircleSize = 40.dp
private val topBarCircleIconSize = 20.dp
private val topBarCircleSideInset = 12.dp
private val topBarCircleTopInset = 6.dp
private val topBarPillCornerRadius = 20.dp

// 悬浮顶栏高度，用于计算消息首项的顶部内衬
internal val chatTopBarFloatingHeight: Dp = topBarCircleSize + topBarCircleTopInset

// 简洁顶栏：左侧栏圆按钮，右侧会话配置 / 后台中心 / 新建共享悬浮胶囊。
@Composable
internal fun ChatTopBar(
    composer: ComposerBindings,
    effectiveConfig: SessionConfig?,
    onMenuClick: () -> Unit,
    onNewChatClick: () -> Unit,
    onOpenSubagent: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val hazeState = composer.hazeState
    // 底盘风格 = 输入框同槽；行层解析一次、菜单圆与右侧胶囊共用
    val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = topBarCircleSideInset,
                end = topBarCircleSideInset,
                top = topBarCircleTopInset,
            ),
        // 左圆钉左、右胶囊钉右：中间整段留空
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatTopBarCircleButton(
            icon = AppIcons.Chat_Menu,
            contentDescription = stringResource(R.string.chat_open_menu),
            onClick = onMenuClick,
            surfaceStyle = surfaceStyle,
            hazeState = hazeState,
        )
        Row(
            modifier = Modifier
                .height(topBarCircleSize)
                .surface(
                    surfaceStyle,
                    RoundedCornerShape(topBarPillCornerRadius),
                    hazeState,
                ),
        ) {
            ChatSessionConfigAction(composer, effectiveConfig) { onClick ->
                ChatTopBarPillButton(
                    icon = AppIcons.Settings_Config,
                    contentDescription = stringResource(R.string.chat_config_box_desc),
                    onClick = onClick,
                )
            }
            BackgroundCenterPillSlot(
                onOpenSubagent = onOpenSubagent,
                hazeState = hazeState,
            )
            ChatTopBarPillButton(
                icon = AppIcons.Chat_New,
                contentDescription = stringResource(R.string.chat_new_chat),
                onClick = onNewChatClick,
            )
        }
    }
}

@Composable
private fun ChatTopBarPillButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(topBarCircleSize).clickable(onClick = onClick),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(topBarCircleIconSize),
        )
    }
}

// 简洁形态的单颗圆按钮：底盘（输入框同槽 composer 风格）+ 居中图标；hazeState 必须传进 surface，否则玻璃态降级成 tint 平涂
@Composable
private fun ChatTopBarCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    surfaceStyle: SurfaceStyle,
    hazeState: HazeState?,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(topBarCircleSize)
            // surface 收口：玻璃闸开且采样源在位 = 真毛玻璃 + 发丝描边；否则颗粒 + 发丝描边
            .surface(surfaceStyle, CircleShape, hazeState)
            .clickable(onClick = onClick),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(topBarCircleIconSize),
        )
    }
}
