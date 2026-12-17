package com.mine.mio.feature.chat.component

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import com.mine.mio.feature.chat.composer.SessionView
import com.mine.mio.feature.chat.composer.SessionViewMenu
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.background.BackgroundCenterPillSlot
import com.mine.mio.feature.chat.composer.ChatSessionConfigAction
import com.mine.mio.feature.chat.composer.ComposerBindings
import com.mine.mio.feature.chat.composer.ConfigBoxMenuController
import com.mine.mio.feature.chat.composer.rememberConfigBoxMenuController

// 悬浮顶栏私有尺寸：圆底盘直径 / 内图标 / 左右边距 / 距状态栏下沿呼吸 / 一体胶囊高与圆角
private val topBarCircleSize = 40.dp
private val topBarCircleIconSize = 20.dp
private val topBarCircleSideInset = 12.dp
private val topBarCircleTopInset = 6.dp
private val topBarPillCornerRadius = 20.dp
private val topBarScrimFadeTail = 16.dp
private const val topBarViewIconFadeMillis = 150

// 悬浮顶栏高度，用于计算消息首项的顶部内衬
internal val chatTopBarFloatingHeight: Dp = topBarCircleSize + topBarCircleTopInset

internal data class ChatTopScrimStops(
    val statusSolidEnd: Float,
    val pillMid: Float,
    val pillBottom: Float,
)

// 顶部渐变遮罩停靠点：状态栏全段纯底色遮挡、顶栏胶囊缝隙柔和衰减、胶囊下方平滑过渡至完全透明。
internal fun computeChatTopScrimStops(
    statusBarTopDp: Float,
    topBarHeightDp: Float,
    fadeTailDp: Float,
): ChatTopScrimStops {
    val safeStatus = statusBarTopDp.coerceAtLeast(0f)
    val safeBar = topBarHeightDp.coerceAtLeast(0f)
    val safeTail = fadeTailDp.coerceAtLeast(0f)
    val total = safeStatus + safeBar + safeTail
    if (total <= 0f) return ChatTopScrimStops(0f, 0f, 0f)
    val statusSolidEnd = (safeStatus / total).coerceIn(0f, 0.85f)
    val pillMid = ((safeStatus + safeBar * 0.55f) / total).coerceIn(statusSolidEnd, 0.92f)
    val pillBottom = ((safeStatus + safeBar) / total).coerceIn(pillMid, 0.98f)
    return ChatTopScrimStops(
        statusSolidEnd = statusSolidEnd,
        pillMid = pillMid,
        pillBottom = pillBottom,
    )
}

// 顶部防穿帮渐变遮罩：叠在滚动消息/轨迹列表之上、悬浮顶栏胶囊之下，且不拦截触控手势。
@Composable
internal fun ChatTopBarScrim(
    statusBarTop: Dp,
    topBarHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val totalHeight = statusBarTop + topBarHeight + topBarScrimFadeTail
    if (totalHeight <= 0.dp) return
    val bg = MaterialTheme.colorScheme.background
    val stops = computeChatTopScrimStops(
        statusBarTopDp = statusBarTop.value,
        topBarHeightDp = topBarHeight.value,
        fadeTailDp = topBarScrimFadeTail.value,
    )
    val colorStops = buildList {
        add(0f to bg)
        if (stops.statusSolidEnd > 0f) add(stops.statusSolidEnd to bg)
        add(stops.pillMid to bg.copy(alpha = 0.88f))
        add(stops.pillBottom to bg.copy(alpha = 0.42f))
        add(1f to bg.copy(alpha = 0f))
    }.toTypedArray()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(totalHeight)
            .background(Brush.verticalGradient(*colorStops)),
    )
}

// 简洁顶栏：左侧栏圆按钮，右侧会话配置 / 后台中心 / 新建共享悬浮胶囊。
@Composable
internal fun ChatTopBar(
    sessionId: String?,
    composer: ComposerBindings,
    effectiveConfig: SessionConfig?,
    configOwner: SessionConfigOwner?,
    onMenuClick: () -> Unit,
    onNewChatClick: () -> Unit,
    view: SessionView, select: (SessionView) -> Unit,
    onOpenSubagent: (String) -> Unit = {},
    configMenuController: ConfigBoxMenuController = rememberConfigBoxMenuController(),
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
        Row(Modifier.height(topBarCircleSize).surface(surfaceStyle, RoundedCornerShape(topBarPillCornerRadius), hazeState)) {
            ChatTopBarPillButton(AppIcons.Chat_Menu, stringResource(R.string.chat_open_menu), onMenuClick, tag = "mio_chat_menu")
            SessionViewMenu(view, select, composer, effectiveConfig, configOwner) { open ->
                ChatTopBarViewButton(view = view, onClick = open)
            }
        }
        Row(
            modifier = Modifier
                .height(topBarCircleSize)
                .surface(
                    surfaceStyle,
                    RoundedCornerShape(topBarPillCornerRadius),
                    hazeState,
                ),
        ) {
            ChatSessionConfigAction(composer, effectiveConfig, configMenuController) { onClick ->
                ChatTopBarPillButton(
                    icon = AppIcons.Settings_Config,
                    contentDescription = stringResource(R.string.chat_config_box_desc),
                    onClick = onClick,
                    tag = "mio_chat_config",
                )
            }
            BackgroundCenterPillSlot(
                sessionId = sessionId,
                onOpenSubagent = onOpenSubagent,
                hazeState = hazeState,
            )
            ChatTopBarPillButton(
                icon = AppIcons.Chat_New,
                contentDescription = stringResource(R.string.chat_new_chat),
                onClick = onNewChatClick,
                tag = "mio_chat_new",
            )
        }
    }
}

@Composable
private fun ChatTopBarViewButton(
    view: SessionView,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(topBarCircleSize).testTag("mio_chat_view_switch").clickable(onClick = onClick),
    ) {
        Crossfade(
            targetState = view,
            animationSpec = tween(topBarViewIconFadeMillis, easing = FastOutSlowInEasing),
            label = "chat-top-bar-view-icon",
        ) { current ->
            val icon = when (current) {
                SessionView.Chat -> AppIcons.Layout
                SessionView.Trace -> AppIcons.History
                SessionView.Stats -> AppIcons.Chat_Gauge
            }
            Icon(
                imageVector = icon,
                contentDescription = "会话视图，当前${current.title}",
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(topBarCircleIconSize),
            )
        }
    }
}

@Composable
private fun ChatTopBarPillButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    tag: String? = null,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(topBarCircleSize)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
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
