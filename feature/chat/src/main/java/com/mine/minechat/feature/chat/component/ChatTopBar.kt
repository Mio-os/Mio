package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.unit.sp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.style.SurfaceStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import com.mine.minechat.feature.chat.ChatUiState
import com.mine.minechat.feature.chat.R
import dev.chrisbanes.haze.HazeState

// ── 顶栏（两形态）私有尺寸（本文件私有，§3.7；跨本模块两处消费的浮动高度见下方 internal）──
// 简洁形态圆底盘直径：与输入栏模型图标 32dp 热区同档、比 M3 48dp 触控虚胖小一号
private val topBarCircleSize = 40.dp
// 圆底盘内图标
private val topBarCircleIconSize = 20.dp
// 圆底盘离屏幕左右边距（2026-10-25 用户定 10dp，原吃 Dimens.spacingL = 16dp ⇒ 与输入栏 barMargin 15dp 不再同源）
private val topBarCircleSideInset = 10.dp
// 圆底盘距状态栏下沿的竖直呼吸（2026-10-25 用户定 5dp，原吃 Dimens.spacingS = 8dp）
private val topBarCircleTopInset = 5.dp

/**
 * 简洁形态的浮动总高（圆 + 上呼吸），供宿主算「顶栏下方第一层浮层」（分页浮条 / 提示条）
 * 的让位量——简洁形态**不占布局高度**，宿主只能按这个常量给同层 overlay 让位。
 */
internal val chatTopBarFloatingHeight: Dp = topBarCircleSize + topBarCircleTopInset

/**
 * 顶栏·普通形态（现行形态，2026-10-24 布局页接入时自 [ChatScaffoldContent] 抽出独立文件）：
 * `CenterAlignedTopAppBar`——左菜单 / 中会话标题（空回退「新聊天」）+ 副标题 / 右新建。
 * 占布局高度（由 Scaffold topBar 槽测量），**无底盘、无毛玻璃**。
 */
@Composable
internal fun ChatTopBarNormal(
    uiState: ChatUiState,
    onMenuClick: () -> Unit,
    onNewChatClick: () -> Unit,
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
            IconButton(onClick = onNewChatClick) {
                Icon(
                    imageVector = AppIcons.Chat_New,
                    contentDescription = stringResource(R.string.chat_new_chat),
                )
            }
        },
    )
}

/**
 * 顶栏·简洁形态（2026-10-24 布局页「主页面·顶栏布局 = 简洁」）：
 * **去掉标题与副标题**，只留左右两颗**带底盘**的圆按钮——底盘与底部输入框同配方
 * （`surfaceStylePack(...).composer` 槽：玻璃开 = 真毛玻璃采样 + 发丝描边；玻璃关 = 颗粒 + 发丝描边，
 * 两态都带描边，观感与输入栏一致），故本顶栏吃「外观·动效·毛玻璃效果」这一道闸。
 *
 * **悬浮语义（用户明令）**：本件不占布局高度，由宿主叠在内容 [Box] 顶部
 * （见 [ChatScaffoldContent]）——消息从它下面滚过、中间留空可直接穿过它，
 * 与底部输入框的悬浮语言一致。命中区只有两颗圆，行本身不拦截触摸。
 */
@Composable
internal fun ChatTopBarSimple(
    onMenuClick: () -> Unit,
    onNewChatClick: () -> Unit,
    hazeState: HazeState?,
    glassBlur: Boolean,
    modifier: Modifier = Modifier,
) {
    // 底盘风格 = 输入框同槽（玻璃闸与采样源在位才真起毛，否则颗粒 + 发丝描边）。
    // 在**行层**解析一次、两颗圆共用：风格包解析是组合期配方，别让每颗圆各算一遍。
    val surfaceStyle = surfaceStylePack(glassBlur && hazeState != null).composer
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = topBarCircleSideInset,
                end = topBarCircleSideInset,
                top = topBarCircleTopInset,
            ),
        // 左圆钉左、右圆钉右：中间整段留空（消息从两颗圆之间穿过）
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
        ChatTopBarCircleButton(
            icon = AppIcons.Chat_New,
            contentDescription = stringResource(R.string.chat_new_chat),
            onClick = onNewChatClick,
            surfaceStyle = surfaceStyle,
            hazeState = hazeState,
        )
    }
}

/**
 * 简洁形态的单颗圆按钮：底盘（输入框同槽 [surfaceStylePack] 的 composer 槽——填充 + 颗粒/玻璃 + 描边）
 * + 居中图标。用 [Box] 而非给 [Icon] 挂 padding：`surface` 只作用在 40dp 圆上，
 * 图标单独钉死 [topBarCircleIconSize]，不受 padding 与 painter 固有尺寸的相互钳制。
 *
 * ⚠ [hazeState] 必须带进 `surface(...)` 的第三个实参：玻璃态（Glass 填充）在没有采样源时
 * **降级成 tint 平涂**（`SurfaceModifier` 的 fallback 分支）——底色有了、模糊和颗粒都没有，
 * 与输入框同槽却不同观感。2026-10-24 用户报障「开了毛玻璃这里却没应用」即此因。
 */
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

/** 标题列：第一行会话标题（空白回退「新聊天」）+ 第二行副标题（可空隐藏）。普通形态专用。 */
@Composable
private fun TitleColumn(uiState: ChatUiState) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = uiState.sessionTitle.ifBlank { stringResource(R.string.chat_new_chat_title) },
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        uiState.headerSubtitle?.let { subtitle ->
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                color = LocalContentColor.current.copy(alpha = 0.65f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
