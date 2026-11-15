package com.mine.minechat.feature.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.theme.Dimens

// 嵌入知识与记忆页时，分类与操作归页内，外层保留唯一的底部页签。
@Composable
internal fun ColumnScope.MemoryInlineContent(
    tab: Int,
    onTabSelect: (Int) -> Unit,
    onShowHistory: () -> Unit,
    onOrganize: () -> Unit,
    organizeLabel: String,
    content: @Composable ColumnScope.(Int) -> Unit,
) {
    Row(
        modifier = Modifier.padding(horizontal = Dimens.pageSideInset),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        listOf(R.string.assistant_memory_tab_view, R.string.assistant_memory_tab_comprehensive)
            .forEachIndexed { index, label ->
                FilterChip(
                    selected = tab == index,
                    onClick = { onTabSelect(index) },
                    label = { Text(stringResource(label)) },
                )
            }
    }
    Row(modifier = Modifier.padding(horizontal = Dimens.pageSideInset)) {
        TextButton(onClick = onShowHistory) { Text(stringResource(R.string.memory_history_title)) }
        TextButton(onClick = onOrganize) { Text(organizeLabel) }
    }
    val stateHolder = rememberSaveableStateHolder()
    stateHolder.SaveableStateProvider(tab) { content(tab) }
}
