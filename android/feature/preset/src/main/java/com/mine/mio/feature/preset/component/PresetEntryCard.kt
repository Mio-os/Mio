package com.mine.mio.feature.preset.component

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.MioSwitch
import com.mine.mio.core.designsystem.component.SwipeCardAction
import com.mine.mio.core.designsystem.component.SwipeDeleteCard
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.feature.preset.R

// 拖拽中的卡片缩放比与挂载动作钮尺寸
private val DraggingScale = 0.95f
private val MountActionButtonSize = 40.dp

// 仍显示启停开关的 marker 标识符白名单：chatHistory 聊天历史槽位
private val ForceToggleIdentifiers = setOf(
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
        EntityCard(
            title = entry.name.ifBlank { entry.identifier },
            subtitle = stringResource(categoryLabelRes(entry)),
            onClick = onClick,
            modifier = Modifier.graphicsLayer {
                scaleX = if (isDragging) DraggingScale else 1f
                scaleY = if (isDragging) DraggingScale else 1f
            },
            leading = {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.DragHandle),
                    contentDescription = null,
                    tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                    modifier = dragHandleModifier,
                )
            },
            trailing = if (showEntryToggle(entry)) {
                {
                    MioSwitch(
                        checked = entry.enabled,
                        onCheckedChange = onToggle,
                    )
                }
            } else {
                null
            },
        )
    }
    if (entry.systemPrompt) {
        card() // systemPrompt 条目不可卸载/删除 → 不套滑动容器
    } else {
        EntrySwipeActions(onUnmount = onUnmount, onDelete = onDelete, content = card)
    }
}

// 未挂载条目卡：收口到公共 EntityCard；非 systemPrompt 可左滑删除
@Composable
internal fun UnmountedEntryCard(
    entry: PresetEntry,
    onClick: () -> Unit,
    onMount: () -> Unit,
    onDelete: () -> Unit,
) {
    val card: @Composable () -> Unit = {
        EntityCard(
            title = entry.name.ifBlank { entry.identifier },
            subtitle = stringResource(categoryLabelRes(entry)),
            onClick = onClick,
            trailing = {
                val buttonShape = MaterialTheme.mioShapes.pill
                Box(
                    modifier = Modifier
                        .size(MountActionButtonSize)
                        .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlRaised), buttonShape),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(buttonShape)
                            .clickable(role = Role.Button, onClick = onMount),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = LocalMioIconPack.current.resolve(MioIconKey.Add),
                            contentDescription = stringResource(R.string.preset_mount),
                            tint = MaterialTheme.styleColors.colorScheme.primary,
                        )
                    }
                }
            },
        )
    }
    if (entry.systemPrompt) {
        card()
    } else {
        EntrySwipeActions(onUnmount = null, onDelete = onDelete, content = card)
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
    val unmountDescription = stringResource(R.string.preset_unmount)
    SwipeDeleteCard(
        onDelete = onDelete,
        modifier = modifier,
        secondaryAction = onUnmount?.let { unmount ->
            SwipeCardAction(
                iconKey = MioIconKey.Close,
                contentDescription = unmountDescription,
                onClick = unmount,
            )
        },
        deleteContentDescription = stringResource(R.string.preset_delete),
        cancelContentDescription = stringResource(R.string.preset_cancel),
        content = content,
    )
}

@Preview(showBackground = true)
@Composable
private fun PresetEntryCardPreview() {
    MioTheme {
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
