package com.mine.minechat.feature.home.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import com.mine.minechat.feature.home.HomeTab
import com.mine.minechat.feature.home.R

// 底部导航栏尺寸（私有集中，§7.7）
private val barHeight = 64.dp        // 栏高（不含导航条 inset）
private val slotIconSize = 26.dp     // 左右槽图标尺寸
private val plusButtonSize = 48.dp   // 中间 + 圆钮直径
private val plusIconSize = 26.dp     // 中间 + 图标尺寸
// 2026-10-19 用户拍板「+ 圆自栏中切出」改版参数：
private val plusGapWidth = 7.dp      // + 圆四周纯留缝宽（栏层 Clear 只挖环形缝、栏矩形轮廓原样——「纯留缝不咬」）
private val plusCenterLift = 14.dp   // + 圆心自栏中心上抬量：栏中心(32) + 14 = 46 = 聊天页双击胶囊中心（气泡底距 15 + 内衬 15 + 行半高 16）——改栏高或聊天输入栏尺寸必须重算
private val plusTopOffset = barHeight / 2 - plusCenterLift - plusButtonSize / 2  // + 圆顶边自栏顶偏移（负 = 冒出栏顶 6dp）

/**
 * 主页家族底部导航栏（三槽：主页 / 中间 + / 设置，2026-09-20 用户拍板）。
 * 2026-09-21 用户拍板：拆共享元素飞行，改整页缩放（主页自聊天胶囊锚点长出、点 + 镜像回放回聊天页）；
 * 2026-09-22 用户拍板改真换页：home 是 nav3 一等路由页——+ 是纯点击端点，转场由 app 壳
 * HomeZoomPane 按本页在场度编排，本组件零转场感知。
 * 2026-09-23 用户拍板「setting 归 home」第二步：本栏由「主页页面内部的组件」升级为
 * **home 家族页签容器的常驻导航壳**（画在页签滑动区之外，切换页签时本栏恒定不动）——
 * 左右两槽改为**按 [selectedTab] 高亮 + 可点**，是主页 ↔ 设置之间唯一的进出通道
 * （设置页签的顶栏标题与返回箭头已按用户明令铲除）。
 * 2026-10-19 用户拍板「+ 圆自栏中切出」：中间 + 升为**栏层之上的独立圆**——48dp、磨砂颗粒面
 * （`surfaceStylePack(false).composer` 槽，不随玻璃开关）、四周 [plusGapWidth] 纯留缝
 * （栏层 Clear 只挖缝环、栏矩形轮廓原样不咬口）；圆心钉在**聊天页双击胶囊正中心**
 * （导航线上方 46dp = 栏中心 32 + [plusCenterLift] 14）——整页缩放焦点与 + 完全同点，
 * 双击热区 → + 的 14dp 错位就此关闭，转场数学零改动（锚点仍由 chat 胶囊上报，HomeZoom 不动）。
 *
 * 底色 `surfaceContainer` **刻意不改**（2026-09-22 用户拍板）：与页面底色 `surfaceContainerLow`
 * 形成一档分层——此前两者同为 `surfaceContainer` 导致本栏视觉上「隐身」（见 app 壳 HomeZoom.kt KDoc）。
 *
 * [modifier] 一律挂到外层 [Box]（栏 + + 圆的共同宿主）上：它是 ParentData 的落点，
 * 挂进内部节点会让整栏退回默认 TopStart。
 */
@Composable
internal fun HomeBottomBar(
    selectedTab: HomeTab,
    onHomeClick: () -> Unit,
    onPlusClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        // 栏本体：贴底全宽、底色分层原样；唯一后处理 = 沿 + 圆四周清出缝环（先内容后挖缝）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // 挖缝需要离屏合成：Clear 只作用本栏层，不会捅穿窗口根（技法同聊天气泡挖胶囊格线环）
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawPlusGapRing()
                }
                .background(MaterialTheme.colorScheme.surfaceContainer),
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
                // 中槽只留横向间隔：+ 圆已升为栏层之上的独立节点（下方 HomePlusCircle）
                Box(modifier = Modifier.weight(1f))
                // 设置槽：切到设置页签（在设置时 primary 高亮）
                tabSlot(
                    selected = selectedTab == HomeTab.Settings,
                    onClick = onSettingsClick,
                    icon = AppIcons.Settings_Preference,
                    contentDescription = stringResource(R.string.home_tab_settings),
                )
            }
        }
        // 中间 +：点击镜像出场回聊天页（缩放回放；app 壳双守卫 + 转场期输入拦截兜底，
        // 见 AppNavHost.onPlusClick / HomeZoom.kt TransitionInputBlocker）。
        // **与页签无关**：在哪个页签点它都是「去 chat」，语义恒定。
        // 画在栏层之上（缝环 Clear 清不到它）；顶边自栏顶冒出 6dp（圆心钉胶囊中心的几何必然）
        HomePlusCircle(
            onPlusClick = onPlusClick,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = plusTopOffset),
        )
    }
}

/**
 * 中间 + 独立圆（2026-10-19 自栏中「切」出）：48dp 磨砂颗粒面（`surfaceStylePack(false).composer`
 * 槽——haze 库保留的颗粒质感，恒颗粒不随玻璃开关）+ `primary` 色 + 图标（原 primaryContainer
 * 实底退役：颗粒面上以 primary 图标保住「主页第一动作」的色彩身份）。
 * 圆心 = 导航线上方 46dp = 聊天页双击胶囊中心（见 [plusCenterLift]）。
 */
@Composable
private fun HomePlusCircle(
    onPlusClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(plusButtonSize)
            // surface 收口：Grain 槽自带 clip(CircleShape)+底色+颗粒+发丝描边；clickable 在其后 → 涟漪被圆裁住
            .surface(surfaceStylePack(false).composer, CircleShape)
            .clickable(onClick = onPlusClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = AppIcons.Add,
            contentDescription = stringResource(R.string.home_tab_new),
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(plusIconSize),
        )
    }
}

/**
 * 栏层：沿 + 圆四周挖 [plusGapWidth] 宽环形缝（BlendMode.Clear 只清环形——「纯留缝不咬」：
 * 栏的矩形轮廓原样，仅缝环处的栏面被清透出页面底色，+ 圆如从栏上切下独立浮出）。
 * 调用层须已离屏合成（CompositingStrategy.Offscreen，Clear 才不会捅穿窗口根）。
 * + 圆本体是栏层**之上**的独立节点（HomePlusCircle），不在这层里，故不会被本环清掉。
 * 圆心取栏顶往下 18dp（= 栏中心上抬 14dp），与栏内导航条 inset 无关（Row 恒在栏层顶部）。
 */
private fun DrawScope.drawPlusGapRing() {
    val gap = plusGapWidth.toPx()
    val radius = plusButtonSize.toPx() / 2f
    drawCircle(
        color = Color.Black, // Clear 只认区域，颜色值无意义
        radius = radius + gap / 2f,
        center = Offset(size.width / 2f, (barHeight / 2 - plusCenterLift).toPx()),
        style = Stroke(width = gap), // 只挖缝环，不挖实心
        blendMode = BlendMode.Clear,
    )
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
