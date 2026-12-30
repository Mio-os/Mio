package com.mine.mio.feature.pets.models

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.R as DesignR
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.EntitySelectCircle
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.pets.pack.LoadedPetPack
import com.mine.mio.core.pets.pack.PetPackEntry

@Composable
internal fun PetModelsScreen(
    state: PetModelsUiState,
    onBack: () -> Unit,
    onImport: () -> Unit,
    onUse: (PetPackEntry) -> Unit,
    onDelete: (PetPackEntry) -> Unit,
    onLoadPack: suspend (String) -> LoadedPetPack<Bitmap>? = { null },
) {
    var actionTarget by remember { mutableStateOf<PetPackEntry?>(null) }
    var deleteTarget by remember { mutableStateOf<PetPackEntry?>(null) }
    var inspectTarget by remember { mutableStateOf<PetPackEntry?>(null) }

    val iconPack = LocalMioIconPack.current
    SettingsPage(
        title = "桌宠动画包",
        onBack = onBack,
        contentScrollable = false,
        topBarActions = {
            MioIconButton(onClick = onImport, enabled = state.loaded && !state.importing) {
                Icon(
                    iconPack.resolve(MioIconKey.Add),
                    contentDescription = "导入动画包",
                    modifier = Modifier.size(Dimens.iconMedium),
                )
            }
        },
    ) {
        when {
            !state.loaded -> Unit
            state.models.isEmpty() && state.error == null && !state.importing ->
                EmptyStateHint("暂无", Modifier.fillMaxSize())
            else -> PetModelList(
                state = state,
                onSelect = onUse,
                onInspect = { inspectTarget = it },
                onMore = { actionTarget = it },
            )
        }
    }

    inspectTarget?.let { pack ->
        PetPackActionsSheet(
            pack = pack,
            loadPack = onLoadPack,
            onDismiss = { inspectTarget = null },
        )
    }

    actionTarget?.let { pack ->
        val actions = buildList {
            add(
                SheetAction(
                    icon = iconPack.resolve(MioIconKey.HomePets),
                    label = "预览动作",
                ) {
                    actionTarget = null
                    inspectTarget = pack
                },
            )
            if (pack != state.selected) {
                add(
                    SheetAction(
                        icon = iconPack.resolve(MioIconKey.Check),
                        label = "设为当前桌宠",
                    ) {
                        actionTarget = null
                        onUse(pack)
                    },
                )
            }
            if (!pack.builtIn) {
                add(
                    SheetAction(
                        icon = iconPack.resolve(MioIconKey.Delete),
                        label = stringResource(DesignR.string.common_delete),
                        destructive = true,
                    ) {
                        actionTarget = null
                        deleteTarget = pack
                    },
                )
            }
        }
        EntityActionSheet(
            title = pack.name,
            actions = actions,
            onDismiss = { actionTarget = null },
        )
    }

    deleteTarget?.let { pack ->
        ConfirmDeleteDialog(
            title = "删除动画包",
            message = if (pack == state.selected) "删除「${pack.name}」会切回内置默认宠并停止桌宠。"
                else "确定删除「${pack.name}」？",
            onDismiss = { deleteTarget = null },
            onConfirm = {
                deleteTarget = null
                onDelete(pack)
            },
        )
    }
}

@Composable
private fun PetModelList(
    state: PetModelsUiState,
    onSelect: (PetPackEntry) -> Unit,
    onInspect: (PetPackEntry) -> Unit,
    onMore: (PetPackEntry) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = LocalSettingsTabsTopInset.current + Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        state.error?.let { error ->
            item(key = "error", contentType = "error") {
                Text(error, color = MaterialTheme.styleColors.colorScheme.error)
            }
        }
        items(state.models, key = { it.id }, contentType = { "pack" }) { pack ->
            val selected = state.selected?.id == pack.id
            val subtitle = buildString {
                if (pack.builtIn) append("内置 · ")
                append("${pack.clipCount} 组动作")
            }
            EntityCard(
                title = pack.name,
                subtitle = subtitle,
                selected = selected,
                onClick = { onInspect(pack) },
                leading = {
                    EntitySelectCircle(
                        selected = selected,
                        unselectedIcon = LocalMioIconPack.current.resolve(MioIconKey.HomePets),
                        contentDescription = "切换到${pack.name}",
                        loading = state.switchingId == pack.id,
                        enabled = !state.importing,
                        onSelect = { if (!selected) onSelect(pack) },
                    )
                },
                onMore = { onMore(pack) },
            )
        }
    }
}

@Preview
@Composable
private fun PetModelsPreview() {
    MioTheme {
        PetModelsScreen(
            state = PetModelsUiState(
                models = listOf(
                    PetPackEntry("builtin:mio_blob", "Mio 小团子", builtIn = true, clipCount = 12),
                    PetPackEntry("fish/pet.json", "大肥鱼", builtIn = false, clipCount = 11),
                ),
                selected = PetPackEntry("builtin:mio_blob", "Mio 小团子", builtIn = true, clipCount = 12),
                loaded = true,
            ),
            onBack = {},
            onImport = {},
            onUse = {},
            onDelete = {},
        )
    }
}
