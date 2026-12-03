package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.theme.textColors

// 裸数字角标共享尺寸：10sp 半粗、向图标外缘右上角偏移 9.5dp（不参与测量，多位数以中心对称外扩）
private val CornerBadgeFontSize = 10.sp
private val CornerBadgeLineHeight = 10.sp
private val CornerBadgeOffsetX = 9.5.dp
private val CornerBadgeOffsetY = (-9.5).dp

// 图标右上角裸数字角标：无气泡无底（不套 M3 Badge 容器），默认主题色，count ≤ 0 不显示；
// 宿主在定尺寸图标盒内调用，外溢画不参与测量不撑盒。消费方：SegmentTabAction / 聊天后台中心
@Composable
fun BoxScope.CornerCountBadge(
    count: Int,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.textColors.link,
) {
    if (count <= 0) return
    Text(
        text = count.toString(),
        style = TextStyle(
            fontSize = CornerBadgeFontSize,
            lineHeight = CornerBadgeLineHeight,
            fontWeight = FontWeight.SemiBold,
        ),
        color = color,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .align(Alignment.Center)
            .wrapContentSize(unbounded = true)
            .offset(x = CornerBadgeOffsetX, y = CornerBadgeOffsetY),
    )
}
