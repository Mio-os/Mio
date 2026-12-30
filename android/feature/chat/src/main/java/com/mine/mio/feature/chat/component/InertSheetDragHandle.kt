package com.mine.mio.feature.chat.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// sheet 拖拽把手（2026-11-13 三拍「还原」，用户令）：
// 视觉外观与上下留白统一委托当前 StylePack 的 controlRenderer.SheetDragHandle() + 外层按压涟漪反馈；
// **只删两个行为，不还原**：长按 tooltip（占位）不回来、点按收面板不回来（onClick 空操作）。
// 把手不拦截拖动 ⇒ 下滑收面板照常（事件直落 sheet Surface 的 draggable）。
// 用法 = `ModalBottomSheet(dragHandle = null)` + 本件作内容首元素。
@Composable
internal fun InertSheetDragHandle(modifier: Modifier = Modifier) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            // clickable 只为白块（ripple indication）；onClick 空操作 = 点按不收面板（用户令）
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
            ) { /* 空操作：点按不收面板（用户令） */ },
        contentAlignment = Alignment.Center,
    ) {
        LocalMioStyleKit.current.controlRenderer.SheetDragHandle()
    }
}
