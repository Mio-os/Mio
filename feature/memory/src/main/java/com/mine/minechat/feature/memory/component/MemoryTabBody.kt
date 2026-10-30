package com.mine.minechat.feature.memory.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.R

/**
 * 单栏身体——**整页记忆页（全局/助手）专用**（2026-10-29 会话页抽离后回归本职）。
 *
 * **空态 = 内容区上下居中**（weight Box + Center，10-22 原版复位）：
 * 宿主是 `SettingsTabsPage` 的 content 槽——内层 Column(fillMaxSize) 提供 ColumnScope，
 * 骨架注释明写「调用方的 tabBody weight(1f) 照旧求值」，weight 在这里天然合法。
 * 10-27 曾把这段删成「垂直居中交宿主壳」给弹窗量高让路——整页宿主（SettingsTabsPage）
 * 根本不兜居中 ⇒ 空态掉到内容区顶上（用户抓的「暂无记忆不上下居中」回归）。
 * 会话弹窗自此自带渲染（`SessionMemorySheetPage` 私有身体），本组件不再服务弹窗宿主，
 * 「量高被分配高污染」的约束随之不复存在——weight Box 回来是安全的。
 *
 * **非空 = 可拖拽常驻池**（[MemoryReorderableList]，整页固定视口宿主专属；
 * 弹窗用的静态卡列分支随会话抽离一并删除——它在生产里只剩弹窗一个消费方）。
 *
 * **[shown] 必须由调用方按该副本自己的页签字号取**（`shown[category]`）：
 * 页签切换动效是 `AnimatedContent` 同时跑两份内容，离场副本拿旧字号、进场副本拿新字号——
 * 若两份都按「当前页签」取数，离场那一页会在点击瞬间被换成新页签数据（左→右气泡原地蒸发、
 * 右→左原地冒出）。**数据按页签可寻址是 Slide 无缝衔接的前提。**
 */
@Composable
internal fun ColumnScope.MemoryTabBody(
    shown: List<MemoryFile>,
    onFileClick: (name: String, category: MemoryCategory) -> Unit,
    onTogglePin: (file: MemoryFile, pinned: Boolean) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onDragFinished: () -> Unit,
) {
    if (shown.isEmpty()) {
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.memory_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    } else {
        MemoryReorderableList(
            files = shown,
            onFileClick = onFileClick,
            onTogglePin = onTogglePin,
            onMove = onMove,
            onDragFinished = onDragFinished,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
