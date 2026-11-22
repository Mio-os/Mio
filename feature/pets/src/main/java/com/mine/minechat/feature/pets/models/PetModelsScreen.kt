package com.mine.minechat.feature.pets.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.window.PopupProperties
import com.mine.minechat.core.designsystem.component.AppPopover
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.pets.model.PetModelEntry

@Composable
internal fun PetModelsScreen(
    state: PetModelsUiState,
    onBack: () -> Unit,
    onImport: () -> Unit,
    onUse: (PetModelEntry) -> Unit,
    onDelete: (PetModelEntry) -> Unit,
) {
    var deleteTarget by remember { mutableStateOf<PetModelEntry?>(null) }
    SettingsPage(
        title = "桌宠模型", onBack = onBack, contentScrollable = false,
        topBarActions = {
            IconButton(onClick = onImport, enabled = state.loaded && !state.busy) {
                Icon(AppIcons.Add, contentDescription = "导入模型", modifier = Modifier.size(Dimens.iconMedium))
            }
        },
    ) {
        when {
            !state.loaded -> Unit
            state.models.isEmpty() && state.error == null && !state.busy -> EmptyStateHint("暂无")
            else -> PetModelList(state, onUse) { deleteTarget = it }
        }
    }
    deleteTarget?.let { model ->
        ConfirmDeleteDialog(
            title = "删除模型",
            message = if (model == state.selected) "删除「${model.name}」会清除当前模型选择并停止桌宠。"
                else "确定删除「${model.name}」？",
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                onDelete(model)
            },
        )
    }
}

@Composable
private fun PetModelList(state: PetModelsUiState, onUse: (PetModelEntry) -> Unit, onDelete: (PetModelEntry) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = LocalSettingsTabsTopInset.current + Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        if (state.busy) item { Text("处理中") }
        state.error?.let { error -> item { Text(error, color = MaterialTheme.colorScheme.error) } }
        items(state.models, key = { it.id }) { model ->
            PetModelRow(model, state.selected == model, !state.busy, { onUse(model) }, { onDelete(model) })
        }
    }
}

@Composable
private fun PetModelRow(model: PetModelEntry, selected: Boolean, enabled: Boolean, onUse: () -> Unit, onDelete: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    AppPopover(expanded = expanded, onDismiss = { expanded = false }, modifier = Modifier.fillMaxWidth()) {
        val open = { if (enabled) expanded = true }
        EntityCard(title = model.name, badge = "使用中".takeIf { selected }, onClick = open, onMore = open)
        DropdownMenu(expanded, onDismissRequest = { expanded = false }, properties = PopupProperties(focusable = false)) {
            DropdownMenuItem(text = { Text("使用") }, enabled = enabled && !selected, onClick = {
                expanded = false
                onUse()
            })
            DropdownMenuItem(text = { Text("删除") }, enabled = enabled, onClick = {
                expanded = false
                onDelete()
            })
        }
    }
}

@Preview
@Composable
private fun PetModelsPreview() {
    MineChatTheme { PetModelsScreen(PetModelsUiState(loaded = true), {}, {}, {}, {}) }
}
