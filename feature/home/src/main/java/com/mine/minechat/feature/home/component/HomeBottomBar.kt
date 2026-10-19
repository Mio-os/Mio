package com.mine.minechat.feature.home.component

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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.surfaceStylePack
import com.mine.minechat.feature.home.HomeTab
import com.mine.minechat.feature.home.R
import com.mine.minechat.feature.home.homeBottomBarHeight

// 底部导航栏尺寸（私有集中，§7.7；栏内容高跨文件共享 = HomeDimens.homeBottomBarHeight）
private val slotIconSize = 26.dp     // 左右槽图标尺寸
private val plusButtonSize = 48.dp   // 中间 + 圆钮直径
private val plusIconSize = 26.dp     // 中间 + 图标尺寸
// 2026-10-19 用户拍板「+ 圆自栏中切出」改版参数（几何预览图 = design/demo/Home底栏加圆网兜曲线预览.html）：
private val plusGapWidth = 5.dp      // 兜弧段与圆的恒定缝宽（两翼向外渐开，不再四周等距；2026-10-19 用户拍板 7→5，圆心/圆径不动）
private val plusCenterLift = 14.dp   // + 圆心自栏中心上抬量：栏中心(32) + 14 = 46 = 聊天页双击胶囊中心（气泡底距 15 + 内衬 15 + 行半高 16）——改栏高或聊天输入栏尺寸必须重算
private val plusTopOffset = homeBottomBarHeight / 2 - plusCenterLift - plusButtonSize / 2  // + 圆顶边自栏顶偏移（负 = 冒出栏顶 6dp）
// 网兜曲线三参（「球压网上，网兜出曲线」——栏上缘下潜兜住圆，切线连续零尖角）：
private val plusWingSpan = 55.dp           // 翼展：平缘让位半宽，栏上缘从此处开始下潜
private val plusWingExitControl = 20.dp    // 翼离场控制臂长（平缘水平切线方向）
private val plusWingArriveControl = 18.dp  // 翼抵达控制臂长（沿 45° 切向接入兜弧）
private const val CircleCubicK = 0.5523f   // 90° 圆弧单三次贝塞尔控制系数（4/3·tan22.5°）
private const val CosSin45 = 0.70710678f  // 45° 三角值（切点 / 切向共用）

/**
 * 主页家族底部导航栏（三槽：主页 / 中间 + / 设置，2026-09-20 用户拍板）。
 * 2026-09-21 用户拍板：拆共享元素飞行，改整页缩放（主页自聊天胶囊锚点长出、点 + 镜像回放回聊天页）；
 * 2026-09-22 用户拍板改真换页：home 是 nav3 一等路由页——+ 是纯点击端点，转场由 app 壳
 * HomeZoomPane 按本页在场度编排，本组件零转场感知。
 * 2026-09-23 用户拍板「setting 归 home」第二步：本栏由「主页页面内部的组件」升级为
 * **home 家族页签容器的常驻导航壳**（画在页签滑动区之外，切换页签时本栏恒定不动）——
 * 左右两槽改为**按 [selectedTab] 高亮 + 可点**，是主页 ↔ 设置之间唯一的进出通道
 * （设置页签的顶栏标题与返回箭头已按用户明令铲除）。
 * 2026-10-19 用户拍板三步「+ 圆自栏中切出」+「悬浮」：
 * ① 圆升为**栏层之上的独立节点**——48dp 磨砂颗粒面（`surfaceStylePack(false).composer` 槽，
 * 不随玻璃开关）、圆心钉在**聊天页双击胶囊正中心**（导航线上方 46dp = 栏中心 32 +
 * [plusCenterLift] 14）——整页缩放焦点与 + 完全同点，转场数学零改动。
 * ② 上缘改**网兜曲线**（先画预览图拍板，见 [HomeBarCradleShape]）：栏缘下潜兜住圆——
 * 两翼贝塞尔切线下潜、兜弧与圆恒 [plusGapWidth] 缝，整条边界切线连续零尖角。
 * ③ **悬浮盖板**（复刻聊天页输入栏的悬浮布局、**明确不要 haze 透光**）：栏不再占布局行，
 * 由容器叠在页签内容之上——内容全出血从栏底滚过，网兜缝里看得见列表滚动；栏面 = `bottomBar`
 * 槽 Grain 配方（surfaceContainer 实底 + softNoise 颗粒 + 发丝描边，**永不走 haze 玻璃线**）。
 *
 * 底色身份**刻意保留**（2026-09-22 用户拍板）：`surfaceContainer` 实底与页面底色
 * `surfaceContainerLow` 形成一档分层（此前两者同色导致本栏「隐身」，见 app 壳 HomeZoom.kt KDoc）。
 *
 * [modifier] 一律挂到外层 [Box]（栏 + + 圆的共同宿主）上：它是 ParentData 的落点，
 * 挂进内部节点会让整栏退回默认 TopStart；悬浮布局下容器以 `Alignment.BottomCenter` 吸底。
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
        // 栏本体：网兜形状的 Grain 面（surfaceContainer 实底 + 颗粒 + 发丝，经 surface() 唯一收口装配）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surface(surfaceStylePack(false).bottomBar, HomeBarCradleShape()),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .height(homeBottomBarHeight),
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
        // 画在栏形状之上（网兜曲线兜着它）；顶边自栏顶冒出 6dp（圆心钉胶囊中心的几何必然）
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
 * 槽——haze 库源码提取的噪点、无透光采样，恒颗粒不随玻璃开关）+ `primary` 色 + 图标。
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
 * 栏体形状 = **网兜曲线**（2026-10-19 用户拍板照预览图落地，design/demo/Home底栏加圆网兜曲线预览.html）：
 * 上缘 = 平缘 → 两翼三次贝塞尔下潜（平缘水平离场、45° 切向抵达）→ 兜弧（与 + 圆恒
 * [plusGapWidth] 缝的 90° 圆弧，单三次贝塞尔等价）→ 对称回平缘；整条边界切线连续零尖角
 * ——「球压网上，网兜出曲线」，缝只在兜弧恒 7dp、两翼向外渐开（等距缝环方案因上缘直角被否）。
 * 栏身自平缘直落本层底部（含导航条 inset 区，底色延续到屏底）。
 * 圆心取栏顶往下 18dp（= 栏中心上抬 14dp），与导航条 inset 无关（Row 恒在栏层顶部）。
 * 作 [Shape] 交给 `surface()` 收口（clip + Grain 填充 + 发丝描边都按本形状装配）；
 * createOutline 仅在尺寸变化时重建（悬浮布局下缩放转场是 graphicsLayer 纯变换，不触发）。
 */
private class HomeBarCradleShape : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val w = size.width
        val h = size.height
        with(density) {
            val cx = w / 2f
            val cy = (homeBottomBarHeight / 2 - plusCenterLift).toPx()
            val rGap = plusButtonSize.toPx() / 2f + plusGapWidth.toPx()  // 兜弧半径 = 圆 + 缝
            val c = CosSin45
            val tx = rGap * c                  // 切点横偏移（±45°）
            val ty = cy + rGap * c             // 切点纵坐标
            val e = plusWingSpan.toPx()
            val k1 = plusWingExitControl.toPx()
            val k2 = plusWingArriveControl.toPx()
            val arcK = rGap * CircleCubicK     // 90° 兜弧的控制臂长
            val path = Path()
            path.moveTo(0f, 0f)
            path.lineTo(cx - e, 0f)
            // 左翼：平缘水平离场 → 沿 45° 切向抵达兜弧左切点
            path.cubicTo(cx - e + k1, 0f, cx - tx - k2 * c, ty - k2 * c, cx - tx, ty)
            // 兜弧：90° 圆弧（单三次贝塞尔等价），与圆恒 7dp
            path.cubicTo(cx - tx + arcK * c, ty + arcK * c, cx + tx - arcK * c, ty + arcK * c, cx + tx, ty)
            // 右翼：对称回平缘（45° 切向离场 → 水平抵达）
            path.cubicTo(cx + tx + k2 * c, ty - k2 * c, cx + e - k1, 0f, cx + e, 0f)
            path.lineTo(w, 0f)
            path.lineTo(w, h)
            path.lineTo(0f, h)
            path.close()
            return Outline.Generic(path)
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
