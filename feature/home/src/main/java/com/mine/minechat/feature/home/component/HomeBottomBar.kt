package com.mine.minechat.feature.home.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.home.HomeTab
import com.mine.minechat.feature.home.R

// 底部导航栏尺寸（私有集中，§7.7）
private val barHeight = 64.dp        // 栏高（不含导航条 inset）
private val slotIconSize = 26.dp     // 左右槽图标尺寸
private val plusButtonSize = 48.dp   // 中间 + 圆钮直径
private val plusIconSize = 26.dp     // 中间 + 图标尺寸

/**
 * 主页家族底部导航栏（三槽：主页 / 中间 + / 设置，2026-09-20 用户拍板）。
 * 2026-09-21 用户拍板：拆共享元素飞行，改整页缩放（主页自聊天胶囊锚点长出、点 + 镜像回放回聊天页）；
 * 2026-09-22 用户拍板改真换页：home 是 nav3 一等路由页——+ 是纯点击端点，转场由 app 壳
 * HomeZoomPane 按本页在场度编排，本组件零转场感知。
 * 2026-09-23 用户拍板「setting 归 home」第二步：本栏由「主页页面内部的组件」升级为
 * **home 家族页签容器的常驻导航壳**（画在页签滑动区之外，切换页签时本栏恒定不动）——
 * 左右两槽改为**按 [selectedTab] 高亮 + 可点**，是主页 ↔ 设置之间唯一的进出通道
 * （设置页签的顶栏标题与返回箭头已按用户明令铲除）。
 *
 * 底色 `surfaceContainer` **刻意不改**（2026-09-22 用户拍板）：与页面底色 `surfaceContainerLow`
 * 形成一档分层——此前两者同为 `surfaceContainer` 导致本栏视觉上「隐身」（见 app 壳 HomeZoom.kt KDoc）。
 *
 * [modifier] 一律挂到 [Surface]（外层直接子节点）上：它是 ParentData 的落点，
 * 挂进内部 Row 会让整栏退回默认 TopStart。
 */
@Composable
internal fun HomeBottomBar(
    selectedTab: HomeTab,
    onHomeClick: () -> Unit,
    onPlusClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(barHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 主页槽：切回主页页签（在主页时 primary 高亮）。**必须可点**——设置页签没有顶栏返回键，
            // 本槽就是它唯一的回路（2026-09-23 改造前这里是不可点的纯指示器）
            tabSlot(
                selected = selectedTab == HomeTab.Home,
                onClick = onHomeClick,
                icon = AppIcons.Home_Tab,
                contentDescription = stringResource(R.string.home_tab_home),
            )
            // 中间 +：点击镜像出场回聊天页（缩放回放；app 壳双守卫 + 转场期输入拦截兜底，
            // 见 AppNavHost.onPlusClick / HomeZoom.kt TransitionInputBlocker）。
            // **与页签无关**：在哪个页签点它都是「去 chat」，语义恒定
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(plusButtonSize)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .clickable(onClick = onPlusClick),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = AppIcons.Add,
                        contentDescription = stringResource(R.string.home_tab_new),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(plusIconSize),
                    )
                }
            }
            // 设置槽：切到设置页签（在设置时 primary 高亮）
            tabSlot(
                selected = selectedTab == HomeTab.Settings,
                onClick = onSettingsClick,
                icon = AppIcons.Settings_Preference,
                contentDescription = stringResource(R.string.home_tab_settings),
            )
        }
    }
}

/**
 * 左右页签槽（两槽同构，抽一处免重复）：选中 `primary`、未选中 `onSurfaceVariant`
 * ——延续本栏既有的「用 tint 表选中」写法（2026-09-20 起），不引入 NavigationBar 的胶囊指示器。
 */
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
            onPlusClick = {},
            onSettingsClick = {},
        )
    }
}
