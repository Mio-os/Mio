package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// 裸数字角标共享尺寸：8sp、中心偏移 6.5dp 落图标右上角（不参与测量，多位数以中心对称外扩）
private val CornerBadgeFontSize = 8.sp
private val CornerBadgeLineHeight = 8.sp
private val CornerBadgeOffsetX = 6.5.dp
private val CornerBadgeOffsetY = (-6.5).dp

// 图标右上角裸数字角标：无气泡无底（不套 M3 Badge 容器），count ≤ 0 不显示；
// 宿主在定尺寸图标盒内调用，外溢画不参与测量不撑盒。消费方：SegmentTabAction / 聊天后台中心
@Composable
fun BoxScope.CornerCountBadge(count: Int, color: Color, modifier: Modifier = Modifier) {
    if (count <= 0) return
    Text(
        text = count.toString(),
        style = TextStyle(
            fontSize = CornerBadgeFontSize,
            lineHeight = CornerBadgeLineHeight,
            fontWeight = FontWeight.Medium,
        ),
        color = color,
        modifier = modifier
            .align(Alignment.Center)
            .offset(x = CornerBadgeOffsetX, y = CornerBadgeOffsetY),
    )
}
