package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.OptionPickerItem
import com.mine.minechat.core.designsystem.component.SettingsPage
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
    WebSearchListContent(settings, onBack, onAdd, onEdit, viewModel::onSetEnabled, viewModel::onSetServiceEnabled)
}

@Composable
private fun WebSearchListContent(
    settings: WebSearchSettings?,
    onBack: () -> Unit,
    onAdd: (WebSearchEngine) -> Unit,
    onEdit: (String) -> Unit,
    onToggle: (Boolean) -> Unit,
    onServiceToggle: (String, Boolean) -> Unit,
) {
    var add by rememberSaveable { mutableStateOf(false) }
    val collectionLabel = stringResource(R.string.tools_web_search_enabled)
    val addLabel = stringResource(R.string.tools_web_search_add)
    SettingsPage(
        title = stringResource(R.string.tools_web_search),
        onBack = onBack,
        topBarActions = {
            Switch(
                checked = settings?.enabled == true,
                enabled = settings != null,
                onCheckedChange = onToggle,
                modifier = Modifier.semantics { contentDescription = collectionLabel },
            )
            IconButton(onClick = { add = true }, enabled = settings != null) {
                Icon(AppIcons.Add, addLabel, Modifier.size(Dimens.iconMedium))
            }
        },
    ) {
        if (settings?.services?.isEmpty() == true) Text(stringResource(R.string.tools_web_search_empty))
        if (settings != null) {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                settings.services.forEach { service ->
                    key(service.id) { SearchServiceCard(service, settings.enabled, onEdit, onServiceToggle) }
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
}

@Composable
private fun SearchServiceCard(
    service: WebSearchService,
    collectionEnabled: Boolean,
    onEdit: (String) -> Unit,
    onToggle: (String, Boolean) -> Unit,
) {
    val label = stringResource(R.string.tools_web_search_toggle, service.displayName)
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
        leading = {
            Switch(
                checked = service.enabled,
                onCheckedChange = { onToggle(service.id, it) },
                modifier = Modifier.semantics { contentDescription = label },
            )
        },
    )
}

@Preview
@Composable
private fun WebSearchListPreview() {
    MineChatTheme { WebSearchListContent(WebSearchSettings(), {}, {}, {}, {}, { _, _ -> }) }
}
