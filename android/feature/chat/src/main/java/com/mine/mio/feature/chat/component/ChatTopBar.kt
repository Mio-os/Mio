package com.mine.mio.feature.chat.component

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.background.BackgroundCenterPillSlot
import com.mine.mio.feature.chat.composer.ChatSessionConfigAction
import com.mine.mio.feature.chat.composer.ComposerBindings
import com.mine.mio.feature.chat.composer.ConfigBoxMenuController
import com.mine.mio.feature.chat.composer.SessionView
import com.mine.mio.feature.chat.composer.SessionViewMenu
import com.mine.mio.feature.chat.composer.rememberConfigBoxMenuController

// 悬浮顶栏私有尺寸：按钮热区 / 内图标 / 距状态栏呼吸高度
private val topBarCircleSize = 40.dp
private val topBarCircleIconSize = 20.dp
private val topBarCircleTopInset = 6.dp
private const val topBarViewIconFadeMillis = 150

// 悬浮顶栏默认高度，保留兼容参考
internal val chatTopBarFloatingHeight: Dp = topBarCircleSize + topBarCircleTopInset

// 简洁顶栏：交互与动作菜单由本层持有，外框与表面材质 100% 委派给当前 StylePack.chatStageRenderer.TopBar（纯平通透，零顶部渐隐遮罩）。
@Composable
internal fun ChatTopBar(
    sessionId: String?,
    composer: ComposerBindings,
    effectiveConfig: SessionConfig?,
    configOwner: SessionConfigOwner?,
    onMenuClick: () -> Unit,
    onNewChatClick: () -> Unit,
    view: SessionView,
    select: (SessionView) -> Unit,
    onOpenSubagent: (String) -> Unit = {},
    configMenuController: ConfigBoxMenuController = rememberConfigBoxMenuController(),
    topInsetHeight: Dp = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() },
    modifier: Modifier = Modifier,
) {
    val hazeState = composer.hazeState
    val iconPack = LocalMioIconPack.current
    LocalMioStyleKit.current.chatStageRenderer.TopBar(
        topInsetHeight = topInsetHeight,
        hazeState = hazeState,
        modifier = modifier,
        leadingSlot = {
            ChatTopBarPillButton(
                icon = iconPack.resolve(MioIconKey.Menu),
                contentDescription = stringResource(R.string.chat_open_menu),
                onClick = onMenuClick,
                tag = "mio_chat_menu",
            )
            SessionViewMenu(view, select, composer, effectiveConfig, configOwner) { open ->
                ChatTopBarViewButton(view = view, onClick = open)
            }
        },
        titleSlot = {},
        trailingSlot = {
            ChatSessionConfigAction(composer, effectiveConfig, configMenuController) { onClick ->
                ChatTopBarPillButton(
                    icon = iconPack.resolve(MioIconKey.SettingsConfig),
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
                icon = iconPack.resolve(MioIconKey.NewChat),
                contentDescription = stringResource(R.string.chat_new_chat),
                onClick = onNewChatClick,
                tag = "mio_chat_new",
            )
        },
    )
}

@Composable
private fun ChatTopBarViewButton(
    view: SessionView,
    onClick: () -> Unit,
) {
    val kit = LocalMioStyleKit.current
    val iconPack = LocalMioIconPack.current
    val instant = LocalReducedMotion.current || kit.tokens.motion.paradigm == MotionParadigm.Instant
    val fadeMs = if (instant) 0 else topBarViewIconFadeMillis
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(topBarCircleSize)
            .clip(kit.tokens.shapes.pill)
            .testTag("mio_chat_view_switch")
            .clickable(onClick = onClick),
    ) {
        Crossfade(
            targetState = view,
            animationSpec = tween(fadeMs, easing = FastOutSlowInEasing),
            label = "chat-top-bar-view-icon",
        ) { current ->
            val icon = when (current) {
                SessionView.Chat -> iconPack.resolve(MioIconKey.Layout)
                SessionView.Trace -> iconPack.resolve(MioIconKey.History)
                SessionView.Stats -> iconPack.resolve(MioIconKey.ChatGauge)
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
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(topBarCircleSize)
            .clip(pillShape)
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
