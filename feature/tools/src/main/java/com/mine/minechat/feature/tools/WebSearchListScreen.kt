package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.PlainToggleRow
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.component.SingleOptionPickerDialog
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.WebSearchEngine
import com.mine.minechat.core.model.WebSearchService
import com.mine.minechat.core.model.WebSearchSettings
import org.koin.androidx.compose.koinViewModel

@Composable
fun WebSearchListScreen(
    onBack: () -> Unit,
    onAdd: (WebSearchEngine) -> Unit,
    onEdit: (String) -> Unit,
    viewModel: WebSearchListViewModel = koinViewModel(),
) {
    val settings by viewModel.state.collectAsStateWithLifecycle()
    WebSearchListContent(settings, onBack, onAdd, onEdit, viewModel::onSetEnabled, viewModel::onRemove)
}

@Composable
private fun WebSearchListContent(
    settings: WebSearchSettings?,
    onBack: () -> Unit,
    onAdd: (WebSearchEngine) -> Unit,
    onEdit: (String) -> Unit,
    onToggle: (Boolean) -> Unit,
    onRemove: (String) -> Unit,
) {
    var add by rememberSaveable { mutableStateOf(false) }
    var menuId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val addLabel = stringResource(R.string.tools_web_search_add)
    val services = settings?.services.orEmpty()
    SettingsPage(
        title = stringResource(R.string.tools_web_search_config),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = { add = true }, enabled = settings != null) {
                Icon(AppIcons.Add, addLabel, Modifier.size(Dimens.iconMedium))
            }
        },
    ) {
        if (settings != null) {
            PlainToggleRow(
                label = stringResource(R.string.tools_web_search_enabled),
                checked = settings.enabled,
                onCheckedChange = onToggle,
            )
            if (services.isEmpty()) Text(stringResource(R.string.tools_web_search_empty))
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                services.forEach { service ->
                    key(service.id) { SearchServiceCard(service, settings.enabled, onEdit) { menuId = service.id } }
                }
            }
        }
    }
    if (add) {
        SingleOptionPickerDialog(
            title = addLabel,
            options = WebSearchEngine.entries.map { OptionPickerItem(it.name, it.label) },
            selectedId = null,
            onSelect = { onAdd(WebSearchEngine.valueOf(it)) },
            onDismiss = { add = false },
        )
    }
    SearchServiceActions(
        menuService = services.firstOrNull { it.id == menuId },
        deleteService = services.firstOrNull { it.id == deleteId },
        onDismissMenu = { menuId = null },
        onRequestDelete = { menuId = null; deleteId = it },
        onDismissDelete = { deleteId = null },
        onConfirmDelete = { deleteId = null; onRemove(it) },
    )
}

@Composable
private fun SearchServiceCard(
    service: WebSearchService,
    collectionEnabled: Boolean,
    onEdit: (String) -> Unit,
    onMore: () -> Unit,
) {
    val status = when {
        !service.enabled -> R.string.tools_web_search_off
        !collectionEnabled -> R.string.tools_web_search_group_off
        !service.connection.configured -> R.string.tools_web_search_unconfigured
        else -> R.string.tools_web_search_available
    }
    EntityCard(
        title = service.displayName,
        subtitle = "${service.toolName} · ${service.connection.engine.label}",
        badge = stringResource(status),
        onClick = { onEdit(service.id) },
        onMore = onMore,
    )
}

@Composable
private fun SearchServiceActions(
    menuService: WebSearchService?,
    deleteService: WebSearchService?,
    onDismissMenu: () -> Unit,
    onRequestDelete: (String) -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmDelete: (String) -> Unit,
) {
    if (menuService != null) {
        EntityActionSheet(
            title = menuService.displayName,
            avatarText = menuService.displayName,
            actions = listOf(
                SheetAction(
                    icon = AppIcons.Settings_Delete,
                    label = stringResource(R.string.tools_web_search_delete),
                    destructive = true,
                    onClick = { onRequestDelete(menuService.id) },
                ),
            ),
            onDismiss = onDismissMenu,
        )
    }
    if (deleteService != null) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.tools_web_search_delete_title),
            message = stringResource(R.string.tools_web_search_delete_message, deleteService.displayName),
            onDismiss = onDismissDelete,
            onConfirm = { onConfirmDelete(deleteService.id) },
        )
    }
}

@Preview
@Composable
private fun WebSearchListPreview() {
    MineChatTheme { WebSearchListContent(WebSearchSettings(), {}, {}, {}, {}, {}) }
}
