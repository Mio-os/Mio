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
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.style.SurfaceStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.chat.ChatUiState
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.background.BackgroundCenterIconButton
import com.mine.minechat.feature.chat.background.BackgroundCenterPillSlot
import com.mine.minechat.feature.chat.composer.ChatSessionConfigAction
import com.mine.minechat.feature.chat.composer.ComposerBindings
import dev.chrisbanes.haze.HazeState

// 顶栏（两形态）私有尺寸：简洁形态圆底盘直径 / 内图标 / 左右边距 / 距状态栏下沿呼吸 / 一体胶囊高与圆角
private val topBarCircleSize = 40.dp
private val topBarCircleIconSize = 20.dp
private val topBarCircleSideInset = 12.dp
private val topBarCircleTopInset = 6.dp
private val topBarPillCornerRadius = 20.dp

// 简洁形态的浮动总高（圆 + 上呼吸）：简洁形态不占布局高度，宿主按此常量给同层 overlay 让位
internal val chatTopBarFloatingHeight: Dp = topBarCircleSize + topBarCircleTopInset

// 普通顶栏：左侧栏、中间会话标题、右侧会话配置 / 后台中心 / 新建。
@Composable
internal fun ChatTopBarNormal(
    uiState: ChatUiState,
    composer: ComposerBindings,
    effectiveConfig: SessionConfig?,
    onMenuClick: () -> Unit,
    onNewChatClick: () -> Unit,
    onOpenSubagent: (String) -> Unit = {},
) {
    CenterAlignedTopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        title = {
            TitleColumn(uiState = uiState)
        },
        navigationIcon = {
            IconButton(onClick = onMenuClick) {
                Icon(
                    imageVector = AppIcons.Chat_Menu,
                    contentDescription = stringResource(R.string.chat_open_menu),
                )
            }
        },
        actions = {
            ChatSessionConfigAction(composer, effectiveConfig) { onClick ->
                IconButton(onClick = onClick) {
                    Icon(
                        imageVector = AppIcons.Settings_Config,
                        contentDescription = stringResource(R.string.chat_config_box_desc),
                        modifier = Modifier.size(Dimens.iconMedium),
                    )
                }
            }
            BackgroundCenterIconButton(
                onOpenSubagent = onOpenSubagent,
                hazeState = composer.hazeState,
            )
            IconButton(onClick = onNewChatClick) {
                Icon(
                    imageVector = AppIcons.Chat_New,
                    contentDescription = stringResource(R.string.chat_new_chat),
                )
            }
        },
    )
}

// 简洁顶栏：左侧栏圆按钮，右侧会话配置 / 后台中心 / 新建共享悬浮胶囊。
@Composable
internal fun ChatTopBarSimple(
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

// 标题：只有会话名（空白回退「新聊天」），单行、居中、省略号收尾
@Composable
private fun TitleColumn(uiState: ChatUiState) {
    Text(
        text = uiState.sessionTitle.ifBlank { stringResource(R.string.chat_new_chat_title) },
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
