package com.mine.minechat.feature.globalconfig.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.feature.globalconfig.R

// 弹层内列表的最大高度（选项可能上百条：预设/世界书/正则都是用户自建库）与选中勾尺寸
private val ChoiceListMaxHeight = 360.dp
private val ChoiceCheckIconSize = 20.dp

/** 单一选项行（key = 落库值，label = 显示名）；key 为空串表示「不使用 / 未绑定」。 */
internal data class GlobalConfigOption(val key: String, val label: String)

/**
 * 单选弹层：本页所有「N 选 1」绑定（注入方式 / 预设 / 知识库 / 环境 / 生图模型）共用。
 * 选中项带主色勾；点行即确认并关闭（不叠二次确认——沿用聊天注入页的既有手感）。
 */
@Composable
internal fun SingleChoiceDialog(
    title: String,
    options: List<GlobalConfigOption>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            if (options.isEmpty()) {
                EmptyStateHint(text = stringResource(R.string.global_config_empty_options))
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = ChoiceListMaxHeight)) {
                    items(items = options, key = { it.key }) { option ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(option.key) }
                                .padding(vertical = Dimens.spacingM),
                        ) {
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (option.key == selectedKey) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (option.key == selectedKey) {
                                Icon(
                                    imageVector = AppIcons.Settings_Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(ChoiceCheckIconSize),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

/**
 * 多选弹层（世界书 / 正则）：勾选在弹层内是**草稿**，点「确定」才整组回写（取消 = 一个键都不写）；
 * 回写顺序按候选清单顺序（与库里引用列表的顺序口径一致，不按点击次序）。
 */
@Composable
internal fun MultiChoiceDialog(
    title: String,
    options: List<GlobalConfigOption>,
    selectedKeys: List<String>,
    onConfirm: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var picked by remember(selectedKeys) { mutableStateOf(selectedKeys.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            if (options.isEmpty()) {
                EmptyStateHint(text = stringResource(R.string.global_config_empty_options))
            } else {
                LazyColumn(modifier = Modifier.heightIn(max = ChoiceListMaxHeight)) {
                    items(items = options, key = { it.key }) { option ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    picked = if (option.key in picked) picked - option.key else picked + option.key
                                }
                                .padding(vertical = Dimens.spacingS),
                        ) {
                            Checkbox(
                                checked = option.key in picked,
                                onCheckedChange = { checked ->
                                    picked = if (checked) picked + option.key else picked - option.key
                                },
                            )
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(options.map { it.key }.filter { it in picked }) },
            ) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
