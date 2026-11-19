package com.mine.minechat.feature.home.component

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.mine.minechat.core.designsystem.component.liquidGlassLensPill
import com.mine.minechat.core.designsystem.component.liquidGlassNavBar
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.feature.home.HomeTab
import com.mine.minechat.feature.home.R
import com.mine.minechat.feature.home.homeBottomBarBottomGap
import com.mine.minechat.feature.home.homeBottomBarHeight
import kotlin.math.roundToInt

private val barHorizontalMargin = 16.dp
private val barInnerPadding = 8.dp
private val barElevation = 6.dp
private val slotIconSize = 23.dp
private val chatOrbSize = 46.dp
private val chatOrbIconSize = 22.dp
private val glassLensHeight = 46.dp
private const val totalSlots = 5
private const val pressScaleOrb = 0.86f
private const val pressScaleTab = 0.88f
private const val glassPressScaleBar = 1.035f
private const val glassPressScaleLens = 1.26f
private const val glassPressScaleIcon = 1.18f

private fun HomeTab.slotIndex(): Int = when (this) {
    HomeTab.Home -> 0
    HomeTab.Pets -> 1
    HomeTab.Creation -> 3
    HomeTab.Settings -> 4
}

@Composable
internal fun HomeBottomBar(
    selectedTab: HomeTab,
    onHomeClick: () -> Unit,
    onPetsClick: () -> Unit,
    onPlusClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onCreationClick: () -> Unit = {},
    glassBackdrop: Backdrop? = null,
    modifier: Modifier = Modifier,
) {
    val isGlass = glassBackdrop != null
    val barStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar, null)
    val floatingStyle = barStyle.copy(elevation = maxOf(barStyle.elevation, barElevation))
    var anyTabPressed by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragSlot by remember { mutableFloatStateOf(selectedTab.slotIndex().toFloat()) }

    val targetSlot = if (dragging) dragSlot else selectedTab.slotIndex().toFloat()
    val animatedSlot by animateFloatAsState(
        targetValue = targetSlot,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "glassLensSlot",
    )
    val activeGlass = isGlass && (anyTabPressed || dragging)
    val barScale by animateFloatAsState(
        targetValue = if (activeGlass) glassPressScaleBar else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 360f),
        label = "glassBarScale",
    )
    val lensScale by animateFloatAsState(
        targetValue = if (activeGlass) glassPressScaleLens else 1f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 360f),
        label = "glassLensScale",
    )

    val selectSlot: (Int) -> Unit = { idx ->
        when {
            idx <= 0 -> onHomeClick()
            idx == 1 -> onPetsClick()
            idx == 3 -> onCreationClick()
            idx >= 4 -> onSettingsClick()
        }
    }

    val barSurfaceMod = if (glassBackdrop != null) {
        Modifier.liquidGlassNavBar(backdrop = glassBackdrop)
    } else {
        Modifier.surface(floatingStyle, CircleShape)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = barHorizontalMargin, end = barHorizontalMargin, bottom = homeBottomBarBottomGap),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(homeBottomBarHeight)
                .graphicsLayer { scaleX = barScale; scaleY = barScale }
                .then(barSurfaceMod)
                .padding(horizontal = barInnerPadding)
                .pointerInput(isGlass, selectedTab) {
                    if (!isGlass) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            val slotW = size.width / totalSlots.toFloat()
                            dragSlot = (offset.x / slotW - 0.5f).coerceIn(0f, (totalSlots - 1).toFloat())
                        },
                        onHorizontalDrag = { change, _ ->
                            val slotW = size.width / totalSlots.toFloat()
                            dragSlot = (change.position.x / slotW - 0.5f).coerceIn(0f, (totalSlots - 1).toFloat())
                        },
                        onDragEnd = {
                            dragging = false
                            val nearest = dragSlot.roundToInt().coerceIn(0, totalSlots - 1)
                            if (nearest != 2) selectSlot(nearest)
                        },
                        onDragCancel = { dragging = false },
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            val slotWidth = maxWidth / totalSlots
            if (glassBackdrop != null) {
                Box(
                    modifier = Modifier
                        .offset { IntOffset((slotWidth.toPx() * animatedSlot).roundToInt(), 0) }
                        .width(slotWidth)
                        .height(glassLensHeight)
                        .graphicsLayer { scaleX = lensScale; scaleY = lensScale }
                        .liquidGlassLensPill(backdrop = glassBackdrop),
                )
            }
            Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                TabSlot(selectedTab == HomeTab.Home, isGlass, { anyTabPressed = it }, onHomeClick, AppIcons.Home_Tab, stringResource(R.string.home_tab_home))
                TabSlot(selectedTab == HomeTab.Pets, isGlass, { anyTabPressed = it }, onPetsClick, AppIcons.Home_Pets, stringResource(R.string.home_tab_pets))
                ChatOrb(onClick = onPlusClick, contentDescription = stringResource(R.string.home_chat_label))
                TabSlot(selectedTab == HomeTab.Creation, isGlass, { anyTabPressed = it }, onCreationClick, AppIcons.Home_Generation, stringResource(R.string.home_tab_creation))
                TabSlot(selectedTab == HomeTab.Settings, isGlass, { anyTabPressed = it }, onSettingsClick, AppIcons.Settings_Preference, stringResource(R.string.home_tab_settings))
            }
        }
    }
}

@Composable
private fun RowScope.ChatOrb(onClick: () -> Unit, contentDescription: String) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressScaleOrb else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "chatOrbScale",
    )
    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(chatOrbSize)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AppIcons.Chat_Text,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(chatOrbIconSize),
            )
        }
    }
}

@Composable
private fun RowScope.TabSlot(
    selected: Boolean,
    isGlass: Boolean,
    onPressedChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    LaunchedEffect(pressed) { onPressedChange(pressed) }
    val targetScale = when {
        pressed && isGlass -> glassPressScaleIcon
        pressed -> pressScaleTab
        else -> 1f
    }
    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "tabScale",
    )
    Box(
        modifier = Modifier
            .weight(1f)
            .height(chatOrbSize)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(slotIconSize),
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun HomeBottomBarPreview() {
    MineChatTheme {
        HomeBottomBar(
            selectedTab = HomeTab.Home,
            onHomeClick = {},
            onPetsClick = {},
            onPlusClick = {},
            onSettingsClick = {},
        )
    }
}
