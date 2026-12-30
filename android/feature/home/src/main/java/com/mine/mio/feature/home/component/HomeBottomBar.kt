package com.mine.mio.feature.home.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.MioFilledIconButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.mioPressFeedback
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.home.HomeTab
import com.mine.mio.feature.home.R
import com.mine.mio.feature.home.homeBottomBarBottomGap
import com.mine.mio.feature.home.homeBottomBarHeight
import kotlin.math.roundToInt

private val barHorizontalMargin = 16.dp
private val homeBarInnerPadding = 8.dp
private val homeSlotIconSize = 23.dp
private val homeChatOrbSize = 46.dp
private val homeIndicatorHeight = 44.dp
private val homeIndicatorHorizontalInset = 6.dp
private val chatOrbIconSize = 22.dp
private const val pressScaleOrb = 0.86f
private const val pressScaleTab = 0.88f

internal const val DEFAULT_HOME_INDICATOR_TAG = "mio_home_bar_indicator"

@Composable
internal fun HomeBottomBar(
    selectedTab: HomeTab,
    onHomeClick: () -> Unit,
    onPetsClick: () -> Unit,
    onPlusClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onCreationClick: () -> Unit = {},
    glassBackdrop: Backdrop? = null,
    pagerPosition: (() -> Float)? = null,
    modifier: Modifier = Modifier,
) {
    val tabs = listOf(
        MioHomeNavTabItem(
            id = HomeTab.Home.name,
            iconKey = MioIconKey.HomeTab,
            contentDescription = stringResource(R.string.home_tab_home),
            testTag = "mio_home_tab_home",
            onClick = onHomeClick,
        ),
        MioHomeNavTabItem(
            id = HomeTab.Pets.name,
            iconKey = MioIconKey.HomePets,
            contentDescription = stringResource(R.string.home_tab_pets),
            testTag = "mio_home_tab_pets",
            onClick = onPetsClick,
        ),
        MioHomeNavTabItem(
            id = HomeTab.Creation.name,
            iconKey = MioIconKey.HomeCreation,
            contentDescription = stringResource(R.string.home_tab_creation),
            testTag = "mio_home_tab_creation",
            onClick = onCreationClick,
        ),
        MioHomeNavTabItem(
            id = HomeTab.Settings.name,
            iconKey = MioIconKey.HomeSettings,
            contentDescription = stringResource(R.string.home_tab_settings),
            testTag = "mio_home_tab_settings",
            onClick = onSettingsClick,
        ),
    )
    val centerAction = MioHomeNavCenterAction(
        iconKey = MioIconKey.ChatText,
        contentDescription = stringResource(R.string.home_chat_label),
        testTag = "mio_home_tab_chat",
        onClick = onPlusClick,
    )
    // 100% 交由当前风格包的 chromeRenderer.HomeBottomBar 驱动；
    // 外部 modifier 由 chromeRenderer 单次承接，defaultContent 不再重复挂载外层 modifier。
    LocalMioStyleKit.current.chromeRenderer.HomeBottomBar(
        tabs = tabs,
        selectedTabIndex = selectedTab.ordinal,
        centerAction = centerAction,
        pagerPosition = pagerPosition,
        glassBackdrop = glassBackdrop,
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = barHorizontalMargin, end = barHorizontalMargin, bottom = homeBottomBarBottomGap),
        ) {
            NormalHomeBottomBar(
                selectedTab = selectedTab,
                tabs = tabs,
                centerAction = centerAction,
                onHomeClick = onHomeClick,
                onPetsClick = onPetsClick,
                onCreationClick = onCreationClick,
                onSettingsClick = onSettingsClick,
                pagerPosition = pagerPosition,
            )
        }
    }
}

// 默认通用底栏：单条 SurfaceSlot.BottomBar 底座 + SurfaceSlot.ControlRaised 连续滑动指示块 + 中央聊天球，
// 零具体材质或光学特判，点击/内容滑页/横拖均服从当前风格包动效范式与按压反馈协议。
@Composable
private fun NormalHomeBottomBar(
    selectedTab: HomeTab,
    tabs: List<MioHomeNavTabItem>,
    centerAction: MioHomeNavCenterAction,
    onHomeClick: () -> Unit,
    onPetsClick: () -> Unit,
    onCreationClick: () -> Unit,
    onSettingsClick: () -> Unit,
    pagerPosition: (() -> Float)?,
) {
    val engine = LocalSurfaceEngine.current
    val iconPack = LocalMioIconPack.current
    val pillShape = MaterialTheme.mioShapes.pill
    val floatingStyle = engine.surface(SurfaceSlot.BottomBar, null)
    val (motion, displaySlot) = rememberHomeBarSlotMotion(selectedTab, pagerPosition)
    val selectSlot: (Int) -> Unit = { idx ->
        when {
            idx <= 0 -> onHomeClick()
            idx == 1 -> onPetsClick()
            idx == 3 -> onCreationClick()
            idx >= 4 -> onSettingsClick()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(homeBottomBarHeight)
            .surface(floatingStyle, pillShape)
            .padding(horizontal = homeBarInnerPadding)
            .homeBarSlotGesture(
                motion = motion,
                displaySlot = displaySlot,
                selectedTab = selectedTab,
                onSelectSlot = selectSlot,
                pass = PointerEventPass.Initial,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        val slotWidth = maxWidth / homeTotalSlots
        val indicatorWidth = (slotWidth - homeIndicatorHorizontalInset * 2).coerceAtLeast(homeIndicatorHeight)
        val indicatorInset = (slotWidth - indicatorWidth) / 2f
        Box(
            modifier = Modifier
                .offset { IntOffset((slotWidth.toPx() * displaySlot + indicatorInset.toPx()).roundToInt(), 0) }
                .testTag(DEFAULT_HOME_INDICATOR_TAG)
                .width(indicatorWidth)
                .height(homeIndicatorHeight)
                .surface(engine.surface(SurfaceSlot.ControlRaised, null), pillShape),
        )
        Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            NormalTabSlot(
                emphasis = slotEmphasis(displaySlot, 0),
                onClick = tabs[0].onClick,
                icon = iconPack.resolve(tabs[0].iconKey),
                contentDescription = tabs[0].contentDescription,
                tag = tabs[0].testTag,
            )
            NormalTabSlot(
                emphasis = slotEmphasis(displaySlot, 1),
                onClick = tabs[1].onClick,
                icon = iconPack.resolve(tabs[1].iconKey),
                contentDescription = tabs[1].contentDescription,
                tag = tabs[1].testTag,
            )
            ChatOrb(
                onClick = centerAction.onClick,
                contentDescription = centerAction.contentDescription,
                icon = iconPack.resolve(centerAction.iconKey),
                testTag = centerAction.testTag,
            )
            NormalTabSlot(
                emphasis = slotEmphasis(displaySlot, 3),
                onClick = tabs[2].onClick,
                icon = iconPack.resolve(tabs[2].iconKey),
                contentDescription = tabs[2].contentDescription,
                tag = tabs[2].testTag,
            )
            NormalTabSlot(
                emphasis = slotEmphasis(displaySlot, 4),
                onClick = tabs[3].onClick,
                icon = iconPack.resolve(tabs[3].iconKey),
                contentDescription = tabs[3].contentDescription,
                tag = tabs[3].testTag,
            )
        }
    }
}

@Composable
private fun RowScope.ChatOrb(
    onClick: () -> Unit,
    contentDescription: String,
    icon: ImageVector,
    testTag: String,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
        MioFilledIconButton(
            onClick = onClick,
            modifier = Modifier
                .size(homeChatOrbSize)
                .testTag(testTag)
                .mioPressFeedback(
                    interactionSource = interaction,
                    pressedScaleOverride = pressScaleOrb,
                )
                .pointerInput(interaction) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val press = PressInteraction.Press(down.position)
                        interaction.tryEmit(press)
                        val up = waitForUpOrCancellation(pass = PointerEventPass.Initial)
                        if (up != null) {
                            interaction.tryEmit(PressInteraction.Release(press))
                        } else {
                            interaction.tryEmit(PressInteraction.Cancel(press))
                        }
                    }
                },
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(chatOrbIconSize),
            )
        }
    }
}

@Composable
private fun RowScope.NormalTabSlot(
    emphasis: Float,
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    tag: String,
) {
    val interaction = remember { MutableInteractionSource() }
    val tint = lerp(MaterialTheme.styleColors.colorScheme.onSurfaceVariant, MaterialTheme.styleColors.colorScheme.primary, emphasis)
    Box(
        modifier = Modifier
            .weight(1f)
            .height(homeChatOrbSize)
            .testTag(tag)
            .mioPressFeedback(
                interactionSource = interaction,
                pressedScaleOverride = pressScaleTab,
            )
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(homeSlotIconSize))
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun HomeBottomBarPreview() {
    MioTheme {
        HomeBottomBar(HomeTab.Home, {}, {}, {}, {})
    }
}
