package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import com.mine.mio.core.designsystem.theme.styleColors
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.mio.core.designsystem.component.TabPagerScrollSpec
import com.mine.mio.core.designsystem.component.rememberGlassDragFollower
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.mioSpring
import kotlin.math.abs
import kotlin.math.roundToInt

private val HomeBarMarginH = 16.dp
private val HomeBarBottomMargin = 14.dp
private val HomeBarHeight = 60.dp
private val HomeBarInnerPadding = 8.dp
private val HomeBarSlotIconSize = 23.dp
private val HomeBarChatOrbSize = 46.dp
private val HomeBarChatOrbIconSize = 22.dp
private val HomeBarIndicatorHeight = 44.dp
private val HomeBarIndicatorHorizontalInset = 6.dp
private const val GlassLensPressedScale = 1.30f
private const val GlassIconPressedScale = 1.22f
private const val GlassDragStretchLimit = 0.14f
private const val PressScaleOrb = 0.86f
private const val DragStretchXFactor = 0.015f
private const val DragStretchYFactor = 0.008f

internal const val LIQUID_GLASS_HOME_LENS_TAG = "mio_liquid_glass_home_lens"

/**
 * 液态玻璃四层色差透镜主页底栏（自持于 `LiquidGlassPack.chromeRenderer`）：
 * Layer 1 液态玻璃底座与落点光晕 + Layer 2 隐藏高亮门板采样层 +
 * Layer 3 浮于图标之上的水滴色散透镜 + Layer 4 统一手势触控层与中央聊天球。
 */
@Composable
internal fun LiquidGlassHomeBottomBar(
    tabs: List<MioHomeNavTabItem>,
    selectedTabIndex: Int,
    centerAction: MioHomeNavCenterAction,
    pagerPosition: (() -> Float)?,
    glassBackdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    if (tabs.isEmpty()) return
    val centerSlot = tabs.size / 2
    val totalSlots = tabs.size + 1
    val clampedTabIndex = selectedTabIndex.coerceIn(0, tabs.lastIndex)
    val settledSlot = tabIndexToSlot(clampedTabIndex, centerSlot)

    val instantCut = LocalReducedMotion.current ||
        LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
    val currentInstantCut by rememberUpdatedState(instantCut)
    val tabsBackdrop = rememberLayerBackdrop()
    val combinedBackdrop = rememberCombinedBackdrop(glassBackdrop, tabsBackdrop)
    val follower = rememberGlassDragFollower(settledSlot.toFloat())
    val fallbackSlot by animateFloatAsState(
        targetValue = settledSlot.toFloat(),
        animationSpec = if (instantCut) snap() else TabPagerScrollSpec,
        label = "liquidGlassHomeBarSlot",
    )
    val liveSlot = pagerPosition?.let { pagePositionToSlot(it(), centerSlot, tabs.size) }
    val lensSlot = when {
        follower.active -> follower.value
        liveSlot != null -> liveSlot
        instantCut -> settledSlot.toFloat()
        else -> fallbackSlot
    }
    val lensLift = rememberGlassLensLift(
        currentPos = { lensSlot },
        settledTarget = settledSlot.toFloat(),
    )
    val pressProgress = lensLift.pressProgress
    val effectivePressProgress: () -> Float = { if (instantCut) 0f else pressProgress.value }
    var dragVelocity by remember { mutableFloatStateOf(0f) }
    var touchPosition by remember { mutableStateOf(Offset.Zero) }

    val latestSlot by rememberUpdatedState(lensSlot)
    val latestSettledSlot by rememberUpdatedState(settledSlot)
    val latestTabs by rememberUpdatedState(tabs)
    val selectSlot: (Int) -> Unit = { slot ->
        slotToTabIndex(slot, centerSlot, latestTabs.size)?.let { tabIdx ->
            latestTabs[tabIdx].onClick()
        }
    }
    val latestSelect by rememberUpdatedState(selectSlot)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = HomeBarMarginH, end = HomeBarMarginH, bottom = HomeBarBottomMargin),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(HomeBarHeight),
            contentAlignment = Alignment.CenterStart,
        ) {
            val innerWidth = maxWidth - HomeBarInnerPadding * 2
            val slotWidth = innerWidth / totalSlots
            val lensWidth = (slotWidth - HomeBarIndicatorHorizontalInset * 2).coerceAtLeast(HomeBarIndicatorHeight)
            val lensInset = (slotWidth - lensWidth) / 2f

            // Layer 1：可见液态玻璃底座 + 落点光晕 + 常规图标
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .liquidGlassNavBar(backdrop = glassBackdrop, pressProgress = effectivePressProgress)
                    .liquidGlassTouchGlow(pressProgress = effectivePressProgress, touchPosition = { touchPosition })
                    .padding(horizontal = HomeBarInnerPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiquidGlassIconsStrip(
                    tabs = tabs,
                    centerSlot = centerSlot,
                    tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                    iconScale = { 1f },
                )
            }

            // Layer 2：隐藏的高亮门板采样层（先画模糊玻璃门板 + 光晕，再画主色放大图标，防透镜戳穿底图）
            Row(
                modifier = Modifier
                    .clearAndSetSemantics {}
                    .fillMaxSize()
                    .alpha(0f)
                    .layerBackdrop(tabsBackdrop)
                    .liquidGlassNavBar(
                        backdrop = glassBackdrop,
                        pressProgress = effectivePressProgress,
                        samplingLayer = true,
                    )
                    .liquidGlassTouchGlow(pressProgress = effectivePressProgress, touchPosition = { touchPosition })
                    .padding(horizontal = HomeBarInnerPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiquidGlassIconsStrip(
                    tabs = tabs,
                    centerSlot = centerSlot,
                    tint = MaterialTheme.styleColors.colorScheme.primary,
                    iconScale = { lerp(1f, GlassIconPressedScale, effectivePressProgress()) },
                )
            }

            // Layer 3：浮在图标之上的水滴放大镜透镜
            Box(
                modifier = Modifier
                    .padding(horizontal = HomeBarInnerPadding)
                    .offset { IntOffset((slotWidth.toPx() * lensSlot + lensInset.toPx()).roundToInt(), 0) }
                    .testTag(LIQUID_GLASS_HOME_LENS_TAG)
                    .width(lensWidth)
                    .height(HomeBarIndicatorHeight)
                    .liquidGlassInteractiveLens(
                        backdrop = combinedBackdrop,
                        pressProgress = effectivePressProgress,
                        scaleXProvider = {
                            val p = effectivePressProgress()
                            if (p <= 0f) {
                                1f
                            } else {
                                val base = lerp(1f, GlassLensPressedScale, p)
                                val stretch = (dragVelocity * DragStretchXFactor)
                                    .coerceIn(-GlassDragStretchLimit, GlassDragStretchLimit)
                                base * (1f + abs(stretch))
                            }
                        },
                        scaleYProvider = {
                            val p = effectivePressProgress()
                            if (p <= 0f) {
                                1f
                            } else {
                                val base = lerp(1f, GlassLensPressedScale, p)
                                val stretch = (dragVelocity * DragStretchYFactor)
                                    .coerceIn(-GlassDragStretchLimit / 2f, GlassDragStretchLimit / 2f)
                                base * (1f - abs(stretch))
                            }
                        },
                    ),
            )

            // Layer 4：统一手势触控层（点击平滑滑向目标、过 touchSlop 才进拖动）+ 中央独立聊天球
            val leftWeight = centerSlot.toFloat()
            val rightWeight = (tabs.size - centerSlot).toFloat()
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = HomeBarInnerPadding)
                    .pointerInput(follower, lensLift, totalSlots, centerSlot) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
                            val slotW = size.width / totalSlots.toFloat()
                            val startIdx = (down.position.x / slotW).toInt().coerceIn(0, totalSlots - 1)
                            if (startIdx == centerSlot) return@awaitEachGesture
                            val startX = down.position.x
                            touchPosition = down.position
                            dragVelocity = 0f
                            var movedPastSlop = false
                            var released = false
                            var lastX = startX
                            var lastSlot = latestSlot
                            lensLift.onPressDown()
                            try {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    touchPosition = change.position
                                    if (!change.pressed) {
                                        released = true
                                        if (!movedPastSlop) {
                                            lensLift.expectTarget(startIdx.toFloat())
                                            latestSelect(startIdx)
                                            lensLift.onPressRelease()
                                        } else {
                                            val raw = lastSlot.roundToInt().coerceIn(0, totalSlots - 1)
                                            val target = if (raw == centerSlot) latestSettledSlot else raw
                                            lensLift.expectTarget(target.toFloat())
                                            latestSelect(target)
                                            dragVelocity = 0f
                                            follower.settleTo(
                                                target.toFloat(),
                                                if (currentInstantCut) snap() else TabPagerScrollSpec,
                                            )
                                            lensLift.onPressRelease()
                                            change.consume()
                                        }
                                        break
                                    }
                                    if (!movedPastSlop && abs(change.position.x - startX) >= viewConfiguration.touchSlop) {
                                        movedPastSlop = true
                                        lastX = change.position.x
                                        val fingerSlot = (change.position.x / slotW - 0.5f)
                                            .coerceIn(0f, (totalSlots - 1).toFloat())
                                        lastSlot = fingerSlot
                                        dragVelocity = 0f
                                        follower.startDrag(latestSlot, fingerSlot)
                                        change.consume()
                                    } else if (movedPastSlop) {
                                        val deltaX = change.position.x - lastX
                                        lastX = change.position.x
                                        val fingerSlot = (change.position.x / slotW - 0.5f)
                                            .coerceIn(0f, (totalSlots - 1).toFloat())
                                        lastSlot = fingerSlot
                                        dragVelocity = deltaX
                                        follower.moveTo(fingerSlot)
                                        change.consume()
                                    }
                                }
                            } finally {
                                if (!released) {
                                    dragVelocity = 0f
                                    follower.cancelDrag()
                                    lensLift.onPressRelease()
                                }
                            }
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leftWeight > 0f) Spacer(Modifier.weight(leftWeight))
                LiquidGlassChatOrb(action = centerAction)
                if (rightWeight > 0f) Spacer(Modifier.weight(rightWeight))
            }
        }
    }
}

@Composable
private fun RowScope.LiquidGlassIconsStrip(
    tabs: List<MioHomeNavTabItem>,
    centerSlot: Int,
    tint: Color,
    iconScale: () -> Float,
) {
    val iconPack = LocalMioIconPack.current
    tabs.take(centerSlot).forEach { tab ->
        LiquidGlassIconCell(
            tab = tab,
            icon = iconPack.resolve(tab.iconKey),
            tint = tint,
            iconScale = iconScale,
        )
    }
    Spacer(Modifier.weight(1f))
    tabs.drop(centerSlot).forEach { tab ->
        LiquidGlassIconCell(
            tab = tab,
            icon = iconPack.resolve(tab.iconKey),
            tint = tint,
            iconScale = iconScale,
        )
    }
}

@Composable
private fun RowScope.LiquidGlassIconCell(
    tab: MioHomeNavTabItem,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    iconScale: () -> Float,
) {
    Box(
        modifier = Modifier
            .weight(1f)
            .height(HomeBarChatOrbSize)
            .semantics { role = Role.Tab }
            .testTag(tab.testTag)
            .graphicsLayer {
                val s = iconScale()
                scaleX = s
                scaleY = s
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = tab.contentDescription,
            tint = tint,
            modifier = Modifier.size(HomeBarSlotIconSize),
        )
    }
}

@Composable
private fun RowScope.LiquidGlassChatOrb(action: MioHomeNavCenterAction) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val instantCut = LocalReducedMotion.current ||
        LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
    val scale by animateFloatAsState(
        targetValue = if (pressed && !instantCut) PressScaleOrb else 1f,
        animationSpec = mioSpring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "liquidGlassChatOrbScale",
    )
    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(HomeBarChatOrbSize)
                .testTag(action.testTag)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(CircleShape)
                .background(MaterialTheme.styleColors.colorScheme.primary)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = action.onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(action.iconKey),
                contentDescription = action.contentDescription,
                tint = MaterialTheme.styleColors.colorScheme.onPrimary,
                modifier = Modifier.size(HomeBarChatOrbIconSize),
            )
        }
    }
}

private fun tabIndexToSlot(tabIndex: Int, centerSlot: Int): Int =
    if (tabIndex < centerSlot) tabIndex else tabIndex + 1

private fun slotToTabIndex(slot: Int, centerSlot: Int, tabCount: Int): Int? = when {
    tabCount <= 0 -> null
    slot < centerSlot -> slot.coerceIn(0, tabCount - 1)
    slot > centerSlot -> (slot - 1).coerceIn(0, tabCount - 1)
    else -> null
}

private fun pagePositionToSlot(pos: Float, centerSlot: Int, tabCount: Int): Float {
    if (tabCount <= 1) return tabIndexToSlot(0, centerSlot).toFloat()
    val clamped = pos.coerceIn(0f, (tabCount - 1).toFloat())
    val leftLast = (centerSlot - 1).toFloat()
    return when {
        clamped <= leftLast -> clamped
        clamped <= centerSlot.toFloat() -> leftLast + (clamped - leftLast) * 2f
        else -> (centerSlot + 1).toFloat() + (clamped - centerSlot.toFloat())
    }
}
