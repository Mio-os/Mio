package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.solidColor
import com.mine.mio.core.designsystem.theme.style.surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.mine.mio.core.designsystem.theme.textColors
import kotlin.math.abs
import kotlin.math.ceil
import com.mine.mio.core.designsystem.theme.mioSpacing

// 滚轮尺寸（私有集中，§7.7）
private val wheelItemHeight = 44.dp
private const val wheelVisibleCount = 5
private val wheelFadeHeight = 32.dp
private val wheelHighlightRadius = 14.dp
private val wheelHighlightPadH = 40.dp

// 「密码锁式」滚轮底部弹层（通用）：可滚动选项列 + 中央高亮条，带惯性与整数项对齐
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun WheelSheet(
    title: String,
    entries: List<String>,
    initialIndex: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialIndex.coerceIn(0, entries.lastIndex),
    )
    val snapBehavior = rememberSnapFlingBehavior(
        lazyListState = listState,
        snapPosition = SnapPosition.Center,
    )

    // 当前选中：视口中心线上的那一项
    val selectedIndex by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val center = (info.viewportStartOffset + info.viewportEndOffset) / 2f
            info.visibleItemsInfo
                .minByOrNull { abs(it.offset + it.size / 2f - center) }
                ?.index
                ?: 0
        }
    }

    MioModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.textColors.primary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Wheel(
                entries = entries,
                listState = listState,
                flingBehavior = snapBehavior,
                selectedIndex = selectedIndex,
            )
            MioButton(
                onClick = { onConfirm(selectedIndex) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaterialTheme.mioSpacing.l)
                    .padding(bottom = MaterialTheme.mioSpacing.xxl),
            ) {
                Text(stringResource(android.R.string.ok))
            }
        }
    }
}

// 滚轮主体：中央高亮条 + 可滚动选项列 + 上下渐隐遮罩
@Composable
internal fun wheelItemHeight(): Dp {
    val density = LocalDensity.current
    val titleLineHeight = MaterialTheme.typography.titleLarge.lineHeight
    val bodyLineHeight = MaterialTheme.typography.bodyLarge.lineHeight
    val scaledLineDp = maxOf(
        if (titleLineHeight.isSpecified) with(density) { ceil(titleLineHeight.toPx()).toDp() } else 0.dp,
        if (bodyLineHeight.isSpecified) with(density) { ceil(bodyLineHeight.toPx()).toDp() } else 0.dp,
    )
    return maxOf(wheelItemHeight, scaledLineDp + MaterialTheme.mioSpacing.s)
}

@Composable
private fun Wheel(
    entries: List<String>,
    listState: LazyListState,
    flingBehavior: FlingBehavior,
    selectedIndex: Int,
) {
    val itemHeight = wheelItemHeight()
    val viewportHeight = itemHeight * wheelVisibleCount

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(viewportHeight),
        contentAlignment = Alignment.Center,
    ) {
        // 中央高亮条（选中项背后的圆角色块，走 CPU 插槽 SurfaceSlot.ControlInset）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = wheelHighlightPadH)
                .height(itemHeight)
                .surface(
                    LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null),
                    com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit.current.shapes.shapeFor(wheelHighlightRadius),
                ),
        )
        LazyColumn(
            state = listState,
            flingBehavior = flingBehavior,
            contentPadding = PaddingValues(vertical = (viewportHeight - itemHeight) / 2),
            modifier = Modifier.fillMaxWidth(),
        ) {
            itemsIndexed(
                items = entries,
                key = { index, label -> "$index:$label" },
                contentType = { _, _ -> "wheel-item" },
            ) { index, label ->
                WheelItem(label = label, selected = index == selectedIndex, itemHeight = itemHeight)
            }
        }
        FadeMask(atTop = true)
        FadeMask(atTop = false)
    }
}

// 单个档位文本：选中高亮加粗，其余次级淡色
@Composable
private fun WheelItem(label: String, selected: Boolean, itemHeight: Dp) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(itemHeight),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = if (selected) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.textColors.primary else MaterialTheme.textColors.secondary,
            maxLines = 1,
        )
    }
}

// 顶部/底部渐隐遮罩：让选项淡入淡出到弹层底色，自动匹配当前 StyleKit 弹层底色
@Composable
private fun BoxScope.FadeMask(atTop: Boolean) {
    val sheetColor = LocalSurfaceEngine.current.dialogContainerColor(solidColor(SchemeColorSlot.SurfaceContainerLow))
    val brush = if (atTop) {
        Brush.verticalGradient(listOf(sheetColor, sheetColor.copy(alpha = 0f)))
    } else {
        Brush.verticalGradient(listOf(sheetColor.copy(alpha = 0f), sheetColor))
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(wheelFadeHeight)
            .align(if (atTop) Alignment.TopCenter else Alignment.BottomCenter)
            .background(brush),
    )
}