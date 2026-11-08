package com.mine.minechat.feature.preset.component

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.editorSwitchColors
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.feature.preset.R
import kotlinx.coroutines.launch

// 拖拽中的卡片缩放比
private val DraggingScale = 0.95f

// 仍显示启停开关的 marker 标识符白名单：结构性槽位（世界书两槽 + 聊天历史）内容实际参与拼装
private val ForceToggleIdentifiers = setOf(
    "worldInfoBefore",
    "worldInfoAfter",
    "chatHistory",
)

// 类别标签文案（判定顺序：注入位置 → 标记 → 全局/重要提示词 → 预设提示词）
@StringRes
internal fun categoryLabelRes(entry: PresetEntry): Int = when {
    entry.injectionPosition == 1 -> R.string.preset_category_injection
    entry.marker -> R.string.preset_category_marker
    entry.systemPrompt && !entry.forbidOverrides -> R.string.preset_category_global_prompt
    entry.systemPrompt && entry.forbidOverrides -> R.string.preset_category_important_prompt
    else -> R.string.preset_category_preset_prompt
}

// 挂载卡是否显示启停开关：非 marker 恒显；marker 仅白名单
private fun showEntryToggle(entry: PresetEntry): Boolean =
    !entry.marker || entry.identifier in ForceToggleIdentifiers

// 已挂载条目卡：拖拽把手 + 名称/类别 + 启停 Switch；非 systemPrompt 可左滑卸载/删除
@Composable
internal fun MountedEntryCard(
    entry: PresetEntry,
    isDragging: Boolean,
    dragHandleModifier: Modifier,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onUnmount: () -> Unit,
    onDelete: () -> Unit,
) {
    val card: @Composable () -> Unit = {
        Card(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = if (isDragging) DraggingScale else 1f
                    scaleY = if (isDragging) DraggingScale else 1f
                }
                .surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), MaterialTheme.shapes.medium),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        ) {
            Row(
                modifier = Modifier.padding(Dimens.entityCardPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.entityCardContentGap),
            ) {
                Icon(
                    imageVector = AppIcons.Provider_Drag,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = dragHandleModifier,
                )
                EntryCardTexts(entry = entry, modifier = Modifier.weight(1f))
                if (showEntryToggle(entry)) {
                    Switch(
                        checked = entry.enabled,
                        onCheckedChange = onToggle,
                        colors = editorSwitchColors(),
                    )
                }
            }
        }
    }
    if (entry.systemPrompt) {
        card() // systemPrompt 条目不可卸载/删除 → 不套滑动容器
    } else {
        EntrySwipeActions(onUnmount = onUnmount, onDelete = onDelete, content = card)
    }
}

// 未挂载条目卡：名称/类别 + 挂载按钮；非 systemPrompt 可左滑删除
@Composable
internal fun UnmountedEntryCard(
    entry: PresetEntry,
    onClick: () -> Unit,
    onMount: () -> Unit,
    onDelete: () -> Unit,
) {
    val card: @Composable () -> Unit = {
        Card(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .surface(solidStyle(SchemeColorSlot.SurfaceContainerHigh), MaterialTheme.shapes.medium),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        ) {
            Row(
                modifier = Modifier.padding(Dimens.entityCardPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.entityCardContentGap),
            ) {
                EntryCardTexts(entry = entry, modifier = Modifier.weight(1f))
                FilledIconButton(onClick = onMount) {
                    Icon(
                        imageVector = AppIcons.Add,
                        contentDescription = stringResource(R.string.preset_mount),
                    )
                }
            }
        }
    }
    if (entry.systemPrompt) {
        card()
    } else {
        EntrySwipeActions(onUnmount = null, onDelete = onDelete, content = card)
    }
}

// 卡片文字区：名称（空名回落 identifier）+ 类别标签（弱色小字）
@Composable
private fun EntryCardTexts(entry: PresetEntry, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = entry.name.ifBlank { entry.identifier },
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(categoryLabelRes(entry)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.textColors.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// 双动作左滑容器：取消挂载 + 删除；onUnmount 为 null 时仅剩删除（未挂载区）
@Composable
private fun EntrySwipeActions(
    onUnmount: (() -> Unit)?,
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
                    Icon(AppIcons.Close, contentDescription = stringResource(R.string.preset_cancel))
                }
                if (onUnmount != null) {
                    FilledIconButton(
                        onClick = {
                            onUnmount()
                            scope.launch { swipeState.reset() }
                        },
                    ) {
                        Icon(AppIcons.Close, contentDescription = stringResource(R.string.preset_unmount))
                    }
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
                    Icon(AppIcons.Settings_Delete, contentDescription = stringResource(R.string.preset_delete))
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
private fun PresetEntryCardPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        ) {
            MountedEntryCard(
                entry = PresetEntry(
                    entryIndex = 0,
                    identifier = "main",
                    name = "主提示词",
                    systemPrompt = true,
                    mounted = true,
                ),
                isDragging = false,
                dragHandleModifier = Modifier,
                onClick = {},
                onToggle = {},
                onUnmount = {},
                onDelete = {},
            )
            MountedEntryCard(
                entry = PresetEntry(
                    entryIndex = 1,
                    identifier = "charDescription",
                    name = "角色描述",
                    marker = true,
                    enabled = false,
                    mounted = true,
                ),
                isDragging = false,
                dragHandleModifier = Modifier,
                onClick = {},
                onToggle = {},
                onUnmount = {},
                onDelete = {},
            )
            UnmountedEntryCard(
                entry = PresetEntry(
                    entryIndex = 2,
                    identifier = "jailbreak",
                    name = "越狱",
                    mounted = false,
                ),
                onClick = {},
                onMount = {},
                onDelete = {},
            )
        }
    }
}
