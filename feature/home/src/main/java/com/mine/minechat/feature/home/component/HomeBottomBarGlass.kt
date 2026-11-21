package com.mine.minechat.feature.home.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.minechat.core.designsystem.component.liquidGlassInteractiveLens
import com.mine.minechat.core.designsystem.component.liquidGlassNavBar
import com.mine.minechat.core.designsystem.component.liquidGlassTouchGlow
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.home.HomeTab
import com.mine.minechat.feature.home.R
import com.mine.minechat.feature.home.homeBottomBarHeight
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val glassLensHeight = 46.dp
private const val totalSlots = 5
private const val centerSlotIndex = 2
private const val glassLensPressedScale = 1.30f
private const val glassIconPressedScale = 1.22f
private const val glassDragStretchLimit = 0.14f

private fun HomeTab.slotIndex(): Int = when (this) {
    HomeTab.Home -> 0
    HomeTab.Pets -> 1
    HomeTab.Creation -> 3
    HomeTab.Settings -> 4
}

// 4 个页签的连续位置 (0..3) 映射到底栏 5 个槽位 (0, 1, 跳过中央 2, 3, 4)
private fun pagePositionToSlot(pos: Float): Float {
    val clamped = pos.coerceIn(0f, 3f)
    return when {
        clamped <= 1f -> clamped
        clamped <= 2f -> 1f + (clamped - 1f) * 2f
        else -> 3f + (clamped - 2f)
    }
}

// 三层真液态玻璃底栏（对齐 AndroidLiquidGlass LiquidBottomTabs）：
// ① 可见玻璃底座 + 手指落点光晕 + 常规图标；② alpha=0 主色放大图标层（录进 tabsBackdrop）；
// ③ 顶层 combinedBackdrop 水滴透镜：按住/长按即刻弹大 1.3x + 高光 + 内外阴影 + 折射图标产生彩虹色散。
@Composable
internal fun GlassHomeBottomBar(
    selectedTab: HomeTab,
    onHomeClick: () -> Unit,
    onPetsClick: () -> Unit,
    onPlusClick: () -> Unit,
    onCreationClick: () -> Unit,
    onSettingsClick: () -> Unit,
    glassBackdrop: Backdrop,
    pagerPosition: (() -> Float)? = null,
) {
    val scope = rememberCoroutineScope()
    val tabsBackdrop = rememberLayerBackdrop()
    val combinedBackdrop = rememberCombinedBackdrop(glassBackdrop, tabsBackdrop)
    val pressProgress = remember { Animatable(0f) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubSlot by remember { mutableFloatStateOf(selectedTab.slotIndex().toFloat()) }
    var pendingTargetSlot by remember { mutableStateOf<Float?>(null) }
    val settledSlot = remember { Animatable(selectedTab.slotIndex().toFloat()) }
    var dragVelocity by remember { mutableFloatStateOf(0f) }
    var touchPosition by remember { mutableStateOf(Offset.Zero) }

    val fallbackSlot by animateFloatAsState(
        targetValue = selectedTab.slotIndex().toFloat(),
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 420f),
        label = "glassLensSlot",
    )
    val livePagerSlot = pagerPosition?.let { pagePositionToSlot(it()) }
    // 松手吸附到目标槽位后，等 pagerState 真正到达目标页才交回实时跟随，杜绝「松手瞬间闪回 A 再滑向 B」
    LaunchedEffect(pendingTargetSlot, livePagerSlot) {
        val pending = pendingTargetSlot ?: return@LaunchedEffect
        if (livePagerSlot == null || abs(livePagerSlot - pending) < 0.03f) {
            pendingTargetSlot = null
        }
    }
    val lensSlot = when {
        scrubbing -> scrubSlot
        pendingTargetSlot != null -> settledSlot.value
        livePagerSlot != null -> livePagerSlot
        else -> fallbackSlot
    }

    val selectSlot: (Int) -> Unit = { idx ->
        when {
            idx <= 0 -> onHomeClick()
            idx == 1 -> onPetsClick()
            idx == 3 -> onCreationClick()
            idx >= 4 -> onSettingsClick()
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth().height(homeBottomBarHeight),
        contentAlignment = Alignment.CenterStart,
    ) {
        val innerWidth = maxWidth - homeBarInnerPadding * 2
        val slotWidth = innerWidth / totalSlots

        // Layer 1：可见液态玻璃底座 + 落点光晕 + 常规图标
        Row(
            modifier = Modifier
                .fillMaxSize()
                .liquidGlassNavBar(backdrop = glassBackdrop, pressProgress = { pressProgress.value })
                .liquidGlassTouchGlow(pressProgress = { pressProgress.value }, touchPosition = { touchPosition })
                .padding(horizontal = homeBarInnerPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconsStrip(tint = MaterialTheme.colorScheme.onSurfaceVariant, iconScale = { 1f })
        }

        // Layer 2：隐藏的高亮门板采样层（先画同款模糊玻璃门板 + 光晕，再画主色放大图标，录进 tabsBackdrop；
        // 确保顶层水滴透镜看到的是「模糊门板 + 主色图标」，绝不把导航栏戳穿露出清晰底图）
        Row(
            modifier = Modifier
                .clearAndSetSemantics {}
                .fillMaxSize()
                .alpha(0f)
                .layerBackdrop(tabsBackdrop)
                .liquidGlassNavBar(backdrop = glassBackdrop, pressProgress = { pressProgress.value }, samplingLayer = true)
                .liquidGlassTouchGlow(pressProgress = { pressProgress.value }, touchPosition = { touchPosition })
                .padding(horizontal = homeBarInnerPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconsStrip(
                tint = MaterialTheme.colorScheme.primary,
                iconScale = { lerp(1f, glassIconPressedScale, pressProgress.value) },
            )
        }

        // Layer 3：浮在图标之上的水滴放大镜透镜（同时折射页面背景 + 主色放大图标）
        Box(
            modifier = Modifier
                .padding(horizontal = homeBarInnerPadding)
                .offset { IntOffset((slotWidth.toPx() * lensSlot).roundToInt(), 0) }
                .width(slotWidth)
                .height(glassLensHeight)
                .liquidGlassInteractiveLens(
                    backdrop = combinedBackdrop,
                    pressProgress = { pressProgress.value },
                    scaleXProvider = {
                        val base = lerp(1f, glassLensPressedScale, pressProgress.value)
                        val stretch = (dragVelocity * 0.015f).coerceIn(-glassDragStretchLimit, glassDragStretchLimit)
                        base * (1f + abs(stretch))
                    },
                    scaleYProvider = {
                        val base = lerp(1f, glassLensPressedScale, pressProgress.value)
                        val stretch = (dragVelocity * 0.008f).coerceIn(-glassDragStretchLimit / 2f, glassDragStretchLimit / 2f)
                        base * (1f - abs(stretch))
                    },
                ),
        )

        // Layer 4：统一手势触控层（按住/长按立刻弹大高光 + 横向滑动折射切页）+ 中央独立聊天球
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = homeBarInnerPadding)
                .pointerInput(selectedTab) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val slotW = size.width / totalSlots.toFloat()
                        val startIdx = (down.position.x / slotW).toInt().coerceIn(0, totalSlots - 1)
                        if (startIdx == centerSlotIndex) return@awaitEachGesture
                        touchPosition = down.position
                        pendingTargetSlot = null
                        scrubbing = true
                        scrubSlot = startIdx.toFloat()
                        dragVelocity = 0f
                        scope.launch { pressProgress.animateTo(1f, spring(0.62f, 360f)) }

                        var lastX = down.position.x
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                val target = scrubSlot.roundToInt().coerceIn(0, totalSlots - 1)
                                val resolvedTarget = if (target == centerSlotIndex) selectedTab.slotIndex() else target
                                val targetF = resolvedTarget.toFloat()
                                pendingTargetSlot = targetF
                                val fromSlot = scrubSlot
                                scope.launch {
                                    settledSlot.snapTo(fromSlot)
                                    settledSlot.animateTo(targetF, spring(0.78f, 440f))
                                }
                                if (target != centerSlotIndex) selectSlot(target)
                                break
                            }
                            dragVelocity = change.position.x - lastX
                            lastX = change.position.x
                            touchPosition = change.position
                            scrubSlot = (change.position.x / slotW - 0.5f).coerceIn(0f, (totalSlots - 1).toFloat())
                            change.consume()
                        }
                        dragVelocity = 0f
                        scrubbing = false
                        scope.launch { pressProgress.animateTo(0f, spring(0.70f, 340f)) }
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.weight(2f))
            ChatOrb(onClick = onPlusClick, contentDescription = stringResource(R.string.home_chat_label))
            Spacer(Modifier.weight(2f))
        }
    }
}

@Composable
private fun RowScope.GlassIconsStrip(tint: Color, iconScale: () -> Float) {
    GlassIconCell(AppIcons.Home_Tab, stringResource(R.string.home_tab_home), tint, iconScale)
    GlassIconCell(AppIcons.Home_Pets, stringResource(R.string.home_tab_pets), tint, iconScale)
    Spacer(Modifier.weight(1f))
    GlassIconCell(AppIcons.Home_Generation, stringResource(R.string.home_tab_creation), tint, iconScale)
    GlassIconCell(AppIcons.Settings_Preference, stringResource(R.string.home_tab_settings), tint, iconScale)
}

@Composable
private fun RowScope.GlassIconCell(icon: ImageVector, desc: String, tint: Color, iconScale: () -> Float) {
    Box(
        modifier = Modifier
            .weight(1f)
            .height(homeChatOrbSize)
            .graphicsLayer {
                val s = iconScale()
                scaleX = s
                scaleY = s
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = desc, tint = tint, modifier = Modifier.size(homeSlotIconSize))
    }
}
