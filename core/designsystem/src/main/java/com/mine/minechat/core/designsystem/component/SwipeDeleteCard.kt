package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlinx.coroutines.launch

/**
 * 条目卡片：左滑露出「取消 / 删除」两个操作（删除为危险色）。
 * 对标 MR 的 SwipeToDismissBox 包装（ScriptCard / PresetEntryCard），
 * 内部 [content] 是任意气泡（OutlinedCard / Card 等），左滑背景由本组件提供。
 * 公共组件（ui/component），供模型 / 正则脚本 / 预设条目等「条目级」列表复用。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeDeleteCard(
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val swipeState = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()

    SwipeToDismissBox(
        state = swipeState,
        backgroundContent = {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(Dimens.spacingS),
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { scope.launch { swipeState.reset() } }) {
                    Icon(AppIcons.Close, contentDescription = stringResource(R.string.swipe_cancel))
                }
                FilledIconButton(
                    onClick = {
                        onDelete()
                        scope.launch { swipeState.reset() }
                    },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Icon(AppIcons.Settings_Delete, contentDescription = stringResource(R.string.swipe_delete))
                }
            }
        },
        enableDismissFromStartToEnd = false,
        modifier = modifier,
    ) {
        content()
    }
}

@Preview(showBackground = true)
@Composable
private fun SwipeDeleteCardPreview() {
    MineChatTheme {
        SwipeDeleteCard(
            onDelete = {},
            modifier = Modifier
                .fillMaxWidth()
                .padding(Dimens.spacingL),
        ) {
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "示例条目",
                    modifier = Modifier.padding(Dimens.spacingL),
                )
            }
        }
    }
}