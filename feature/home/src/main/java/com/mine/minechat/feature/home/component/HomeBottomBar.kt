package com.mine.minechat.feature.home.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.feature.home.HomeTab
import com.mine.minechat.feature.home.R
import com.mine.minechat.feature.home.homeBottomBarHeight

private val slotIconSize = 26.dp
private val chatPillWidth = 68.dp
private val chatPillHeight = 34.dp
private val chatIconSize = 18.dp
private val chatLabelGap = 3.dp

@Composable
internal fun HomeBottomBar(
    selectedTab: HomeTab,
    onHomeClick: () -> Unit,
    onPetsClick: () -> Unit,
    onPlusClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onCreationClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val barStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar, null)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) {}
            .surface(barStyle.copy(stroke = null), RectangleShape)
            .drawBehind {
                barStyle.stroke?.let { drawRect(it.color, size = Size(size.width, it.width.toPx().coerceAtLeast(1f))) }
            }
            .navigationBarsPadding()
            .height(homeBottomBarHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabSlot(selectedTab == HomeTab.Home, onHomeClick, AppIcons.Home_Tab, stringResource(R.string.home_tab_home))
        tabSlot(selectedTab == HomeTab.Pets, onPetsClick, AppIcons.Home_Pets, stringResource(R.string.home_tab_pets))
        ChatPill(onClick = onPlusClick, modifier = Modifier.weight(1f))
        tabSlot(selectedTab == HomeTab.Creation, onCreationClick, AppIcons.Home_Generation, "创作库")
        tabSlot(selectedTab == HomeTab.Settings, onSettingsClick, AppIcons.Settings_Preference, stringResource(R.string.home_tab_settings))
    }
}

@Composable
private fun ChatPill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Surface(
            onClick = onClick,
            modifier = Modifier.width(chatPillWidth),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Row(
                modifier = Modifier.height(chatPillHeight),
                horizontalArrangement = Arrangement.spacedBy(chatLabelGap, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.Chat_Text, contentDescription = null, modifier = Modifier.size(chatIconSize))
                Text(stringResource(R.string.home_chat_label), style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
        }
    }
}

// 左右页签槽：选中 primary、未选中 onSurfaceVariant
@Composable
private fun RowScope.tabSlot(
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
) {
    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
        IconButton(onClick = onClick) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(slotIconSize),
            )
        }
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
