package com.mine.minechat.feature.memory.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.R

/**
 * 单栏（单个页签副本）的身体：空态 / 可拖拽常驻池 / 普通卡片列。
 *
 * **[category] 必须由调用方按该副本自己的页签字号决定（2026-10-25 用户逐帧取证）**：
 * 页签切换动效是 `AnimatedContent` 同时跑两份内容，离场副本拿旧字号、进场副本拿新字号——
 * 若两份都按「当前页签」取数，离场那一页会在点击瞬间被换成新页签数据（左→右气泡原地蒸发、
 * 右→左气泡原地冒出，然后才滑空动画）。**数据按页签可寻址是这个动效成立的前提。**
 *
 * **滚动与避让一律归宿主**：静态卡列**不自滚、不自避让**（同轴双滚 + 双重避让 = 2026-10-27 事故）——
 * 弹窗宿主（SheetDetailPage 壳滚）量的是内容自然高，这里多一层自滚/自 padding 都会顶进量高账。
 * 拖拽排序（[onMove] 非空）走 [MemoryReorderableList]（LazyColumn）——**只限整页固定视口宿主**：
 * 弹窗页 2026-10-27 拍板退役拖拽传 `onMove = null`（LazyColumn 有界必填满，量不出自然高，
 * 动态撑高无从谈起）。
 */
@Composable
internal fun ColumnScope.MemoryTabBody(
    category: MemoryCategory,
    shown: List<MemoryFile>,
    onFileClick: (name: String, category: MemoryCategory) -> Unit,
    onTogglePin: ((MemoryFile, Boolean) -> Unit)?,
    onMove: ((Int, Int) -> Unit)?,
    onDragFinished: (() -> Unit)?,
) {
    if (shown.isEmpty()) {
        // 空态提示 = 文字自然高，**不撑满**（撑满被测容器 = 量到"分配高"，2026-10-27 事故）；
        // 垂直居中由宿主壳负责，**水平居中归自己**（fillMaxWidth + TextAlign.Center，2026-10-27 用户抓左对齐）。
        Text(
            text = stringResource(R.string.memory_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
    } else if (onMove != null && onTogglePin != null) {
        MemoryReorderableList(
            files = shown,
            onFileClick = onFileClick,
            onTogglePin = onTogglePin,
            onMove = onMove,
            onDragFinished = onDragFinished,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        // 静态卡列：**气泡视觉与拖拽分支逐字同款**（独立 EntityCard + 行尾常驻开关，仅去拖拽修饰）；
        // 滚动与页脚避让全归宿主壳——禁自滚（verticalScroll）与自避让（segmentTabClearance）；
        // **底部呼吸 spacingM**（2026-10-27 用户抓「贴底 0 距离」）：壳的避让只保底部栏占位，
        // 卡列自身再留 ≥10dp——滚到底最后一张气泡也不贴药丸（对齐设置页观感）。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Dimens.spacingM, bottom = Dimens.spacingM),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            shown.forEach { file ->
                EntityCard(
                    title = file.name,
                    subtitle = file.description.ifBlank { null },
                    onClick = { onFileClick(file.name, file.category) },
                    trailing = onTogglePin?.let { toggle ->
                        { PinSwitch(file = file, onToggle = toggle) }
                    },
                )
            }
        }
    }
}

