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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.style.SurfaceStroke
import com.mine.minechat.feature.home.HomeTab
import com.mine.minechat.feature.home.R
import com.mine.minechat.feature.home.homeBottomBarHeight

// 底部导航栏尺寸（私有集中；栏内容高跨文件共享 = HomeDimens.homeBottomBarHeight）
private val slotIconSize = 26.dp     // 左右槽图标尺寸
private val plusButtonSize = 48.dp   // 中间 + 圆钮直径
private val plusIconSize = 26.dp     // 中间 + 图标尺寸
// + 圆自栏中切出改版参数：
private val plusGapWidth = 5.dp      // 兜弧段与圆的恒定缝宽
private val plusCenterLift = 14.dp   // + 圆心自栏中心上抬量（圆心钉在聊天页双击胶囊中心，改栏高须重算）
private val plusTopOffset = homeBottomBarHeight / 2 - plusCenterLift - plusButtonSize / 2  // + 圆顶边自栏顶偏移（负 = 冒出栏顶 6dp）
// 网兜曲线三参（栏上缘下潜兜住圆，切线连续零尖角）：
private val plusWingSpan = 55.dp           // 翼展：平缘让位半宽
private val plusWingExitControl = 20.dp    // 翼离场控制臂长
private val plusWingArriveControl = 18.dp  // 翼抵达控制臂长
private const val CircleCubicK = 0.5523f   // 90° 圆弧单三次贝塞尔控制系数
private const val CosSin45 = 0.70710678f  // 45° 三角值

// 主页家族底部导航栏：悬浮盖板，左右槽切主页/设置页签，中间 + 回聊天页；
// 描边改版（2026-11-13）：只描网兜顶线，左/右/底三边不描；
// modifier 须挂外层 Box（栏 + 圆共同宿主，ParentData 落点）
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
    Box(modifier = modifier) {
        // 栏本体：网兜形状的 Grain 面；整圈 border 拆除，顶线单描见 drawCradleTopStroke
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .surface(barStyle.copy(stroke = null), HomeBarCradleShape())
                .drawBehind { barStyle.stroke?.let { drawCradleTopStroke(it) } },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .height(homeBottomBarHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 主页槽：切回主页页签（设置页签无返回键，本槽是唯一回路）
                tabSlot(
                    selected = selectedTab == HomeTab.Home,
                    onClick = onHomeClick,
                    icon = AppIcons.Home_Tab,
                    contentDescription = stringResource(R.string.home_tab_home),
                )
                tabSlot(
                    selected = selectedTab == HomeTab.Pets,
                    onClick = onPetsClick,
                    icon = AppIcons.Home_Pets,
                    contentDescription = stringResource(R.string.home_tab_pets),
                )
                // 中槽只留横向间隔：+ 圆是栏层之上的独立节点
                Box(modifier = Modifier.weight(1f))
                tabSlot(selected = selectedTab == HomeTab.Creation, onClick = onCreationClick,
                    icon = AppIcons.Home_Generation, contentDescription = "创作库")
                // 设置槽：切到设置页签
                tabSlot(
                    selected = selectedTab == HomeTab.Settings,
                    onClick = onSettingsClick,
                    icon = AppIcons.Settings_Preference,
                    contentDescription = stringResource(R.string.home_tab_settings),
                )
            }
        }
        // 中间 +：点击回聊天页，与页签无关；画在栏形状之上，顶边冒出栏顶 6dp
        HomePlusCircle(
            onPlusClick = onPlusClick,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = plusTopOffset),
        )
    }
}

// 中间 + 独立圆：48dp 磨砂颗粒面 + primary 色 + 图标，圆心钉在聊天页双击胶囊中心
@Composable
private fun HomePlusCircle(
    onPlusClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(plusButtonSize)
            // surface 收口：自带圆裁剪 + 底色 + 颗粒 + 发丝；涟漪被圆裁住
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, null), CircleShape)
            .clickable(onClick = onPlusClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = AppIcons.Chat_Text,
            contentDescription = stringResource(R.string.home_tab_new),
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(plusIconSize),
        )
    }
}

// 栏体形状 = 网兜曲线：平缘 → 两翼贝塞尔下潜 → 兜弧（与圆恒缝）→ 对称回平缘，切线连续零尖角
private class HomeBarCradleShape : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val path = density.cradleTopPath(size.width)
        path.lineTo(size.width, size.height)
        path.lineTo(0f, size.height)
        path.close()
        return Outline.Generic(path)
    }
}

// 网兜顶线：左缘 → 平缘 → 左翼贝塞尔下潜 → 兜弧（与圆恒缝）→ 右翼回平缘 → 右缘；
// 形状顶边与顶描边共用同一几何，改曲线只改这一处
private fun Density.cradleTopPath(w: Float): Path {
    val cx = w / 2f
    val cy = (homeBottomBarHeight / 2 - plusCenterLift).toPx()
    val rGap = plusButtonSize.toPx() / 2f + plusGapWidth.toPx()  // 兜弧半径 = 圆 + 缝
    val c = CosSin45
    val tx = rGap * c                  // 切点横偏移
    val ty = cy + rGap * c             // 切点纵坐标
    val e = plusWingSpan.toPx()
    val k1 = plusWingExitControl.toPx()
    val k2 = plusWingArriveControl.toPx()
    val arcK = rGap * CircleCubicK     // 90° 兜弧的控制臂长
    return Path().apply {
        moveTo(0f, 0f)
        lineTo(cx - e, 0f)
        // 左翼：水平离场 → 45° 切向抵达兜弧左切点
        cubicTo(cx - e + k1, 0f, cx - tx - k2 * c, ty - k2 * c, cx - tx, ty)
        // 兜弧：90° 圆弧，与圆恒缝
        cubicTo(cx - tx + arcK * c, ty + arcK * c, cx + tx - arcK * c, ty + arcK * c, cx + tx, ty)
        // 右翼：对称回平缘
        cubicTo(cx + tx + k2 * c, ty - k2 * c, cx + e - k1, 0f, cx + e, 0f)
        lineTo(w, 0f)
    }
}

// 顶描边：只沿网兜顶线描发丝（左/右/底三边不描）；
// 线整体下移半宽保整宽可见（surface 的 clip 已裁掉线外半，与 border 内缩观感一致）
private fun DrawScope.drawCradleTopStroke(stroke: SurfaceStroke) {
    val widthPx = stroke.width.toPx()
    translate(left = 0f, top = widthPx / 2f) {
        drawPath(
            path = cradleTopPath(size.width),
            color = stroke.color,
            style = Stroke(width = widthPx),
        )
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
