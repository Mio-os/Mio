package com.mine.mio.feature.chat.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.style.dataTrackSurface
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors

// 把手私有尺寸（集中声明；照抄 M3 1.5 BottomSheetDefaults.DragHandle 默认值：32×4 横条 + 上下各 22dp 留白）
private val HandleWidth = 32.dp
private val HandleHeight = 4.dp
private val HandleTopPadding = 22.dp
private val HandleBottomPadding = 22.dp

// sheet 拖拽把手（2026-11-13 三拍「还原」，用户令）：
// 外观与按压反馈照 M3 原装还原——32×4 横条（onSurfaceVariant）+ 上下各 22dp 留白 + 按压白块
// （bounded ripple，宿主 = 全宽 × 把手区高 48dp，与 M3 包装层 clickable 同构）；
// **只删两个行为，不还原**：长按 tooltip（占位）不回来、点按收面板不回来（onClick 空操作）。
// 把手不拦截拖动 ⇒ 下滑收面板照常（事件直落 sheet Surface 的 draggable）。
// 用法 = `ModalBottomSheet(dragHandle = null)` + 本件作内容首元素。
@Composable
internal fun InertSheetDragHandle(modifier: Modifier = Modifier) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            // clickable 只为白块（ripple indication）；onClick 空操作 = 点按不收面板
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
            ) { /* 空操作：点按不收面板（用户令） */ }
            .padding(top = HandleTopPadding, bottom = HandleBottomPadding),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = HandleWidth, height = HandleHeight)
                .surface(dataTrackSurface(MaterialTheme.styleColors.colorScheme.onSurfaceVariant), MaterialTheme.mioShapes.pill),
        )
    }
}
