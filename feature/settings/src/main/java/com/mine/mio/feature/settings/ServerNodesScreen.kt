package com.mine.mio.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.R as DesignR
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.SectionLabel
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.core.domain.remote.RemoteServerNode
import com.mine.mio.feature.settings.component.LocalEngineCard
import com.mine.mio.feature.settings.component.LocalNodeServerCard
import com.mine.mio.feature.settings.component.LocalServerPortDialog
import com.mine.mio.feature.settings.component.ServerNodeCard
import com.mine.mio.feature.settings.component.ServerNodeEditorDialog
import org.koin.androidx.compose.koinViewModel

private val TopBarActionIconSize = 20.dp
private val EmptyHintPadding = 32.dp

@Composable
fun ServerNodesScreen(
    viewModel: ServerNodesViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val copiedHint = stringResource(R.string.settings_local_server_copied)
    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, copiedHint, Toast.LENGTH_SHORT).show()
    }
    ServerNodesScreenContent(
        uiState = uiState,
        onBack = onBack,
        onAddClick = viewModel::openAddEditor,
        onEditClick = viewModel::openEditEditor,
        onSwitchLocal = viewModel::switchToLocal,
        onSwitchNode = viewModel::switchToNode,
        onDeleteNode = viewModel::deleteNode,
        onToggleLocalServerMode = viewModel::onToggleLocalServerMode,
        onToggleRustEngine = viewModel::onToggleRustEngine,
        onToggleLocalServerExposeLan = viewModel::onToggleLocalServerExposeLan,
        onOpenPortEditor = viewModel::openPortEditor,
        onPortTextChange = viewModel::onPortTextChange,
        onSavePortEditor = viewModel::savePortEditor,
        onDismissPortEditor = viewModel::dismissPortEditor,
        onCopyLocalAddress = { copyText("mio_server_url", it) },
        onCopyLocalToken = { copyText("mio_server_token", uiState.localServer.token) },
        onRotateLocalToken = viewModel::onRotateLocalServerToken,
        onEditorNameChange = viewModel::onEditorNameChange,
        onEditorUrlChange = viewModel::onEditorUrlChange,
        onEditorTokenChange = viewModel::onEditorTokenChange,
        onEditorTest = viewModel::testEditorConnection,
        onEditorSave = viewModel::saveEditorNode,
        onEditorDismiss = viewModel::dismissEditor,
    )
}

@Composable
internal fun ServerNodesScreenContent(
    uiState: ServerNodesUiState,
    onBack: () -> Unit,
    onAddClick: () -> Unit,
    onEditClick: (RemoteServerNode) -> Unit,
    onSwitchLocal: () -> Unit,
    onSwitchNode: (String) -> Unit,
    onDeleteNode: (String) -> Unit,
    onToggleLocalServerMode: (Boolean) -> Unit = {},
    onToggleRustEngine: (Boolean) -> Unit = {},
    onToggleLocalServerExposeLan: (Boolean) -> Unit = {},
    onOpenPortEditor: () -> Unit = {},
    onPortTextChange: (String) -> Unit = {},
    onSavePortEditor: () -> Unit = {},
    onDismissPortEditor: () -> Unit = {},
    onCopyLocalAddress: (String) -> Unit = {},
    onCopyLocalToken: () -> Unit = {},
    onRotateLocalToken: () -> Unit = {},
    onEditorNameChange: (String) -> Unit,
    onEditorUrlChange: (String) -> Unit,
    onEditorTokenChange: (String) -> Unit,
    onEditorTest: () -> Unit,
    onEditorSave: () -> Unit,
    onEditorDismiss: () -> Unit,
) {
    val isLocalActive = uiState.activeState.activeNodeId == LOCAL_SERVER_NODE_ID
    var actionNode by remember { mutableStateOf<RemoteServerNode?>(null) }
    val localTitle = stringResource(R.string.settings_server_node_local)
    val localSubtitle = when {
        uiState.localServer.isServerMode -> uiState.localServer.loopbackUrl
        isLocalActive -> stringResource(R.string.settings_server_node_active)
        else -> stringResource(R.string.settings_server_node_local_desc)
    }
    SettingsPage(
        title = stringResource(R.string.settings_server_nodes),
        onBack = onBack,
        topBarActions = {
            IconButton(onClick = onAddClick) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.settings_server_node_add),
                    modifier = Modifier.size(TopBarActionIconSize),
                )
            }
        },
    ) {
        uiState.bannerMessage?.let { error ->
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.textColors.danger,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            SectionLabel(text = stringResource(R.string.settings_local_engine_section))
            LocalEngineCard(
                useRustEngine = uiState.localServer.useRustEngine,
                rustAvailable = uiState.localServer.rustEngineAvailable,
                busy = uiState.localServerBusy || uiState.localServer.starting,
                onSelectRustEngine = onToggleRustEngine,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            SectionLabel(text = stringResource(R.string.settings_server_node_local_section))
            ServerNodeCard(
                title = localTitle,
                subtitle = localSubtitle,
                selected = isLocalActive,
                switching = uiState.switchingNodeId == LOCAL_SERVER_NODE_ID,
                selectDescription = stringResource(R.string.settings_server_node_switch) + localTitle,
                onSelect = { if (!isLocalActive) onSwitchLocal() },
                onClick = { if (!isLocalActive) onSwitchLocal() },
            )
            LocalNodeServerCard(
                state = uiState.localServer,
                busy = uiState.localServerBusy,
                onToggleServerMode = onToggleLocalServerMode,
                onToggleExposeLan = onToggleLocalServerExposeLan,
                onOpenPortEditor = onOpenPortEditor,
                onCopyAddress = onCopyLocalAddress,
                onCopyToken = onCopyLocalToken,
                onRotateToken = onRotateLocalToken,
                showTitle = false,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
            SectionLabel(text = stringResource(R.string.settings_server_node_remote_section))
            com.mine.mio.core.designsystem.component.LoadableListContent(
                loaded = uiState.loaded,
                isEmpty = uiState.nodes.isEmpty(),
                emptyText = stringResource(R.string.settings_server_nodes_empty),
                emptyContent = {
                    EmptyStateHint(
                        text = stringResource(R.string.settings_server_nodes_empty),
                        modifier = Modifier.padding(EmptyHintPadding),
                    )
                },
            ) {
                uiState.nodes.forEach { node ->
                    key(node.id) {
                        val isActive = uiState.activeState.activeNodeId == node.id
                        val subtitle = buildString {
                            append(node.baseUrl)
                            if (node.lastOsName.isNotBlank()) append(" · ${node.lastOsName}")
                        }
                        ServerNodeCard(
                            title = node.name,
                            subtitle = subtitle,
                            selected = isActive,
                            switching = uiState.switchingNodeId == node.id,
                            selectDescription = stringResource(R.string.settings_server_node_switch) + node.name,
                            onSelect = { if (!isActive) onSwitchNode(node.id) },
                            onClick = { onEditClick(node) },
                            onMore = { actionNode = node },
                        )
                    }
                }
            }
        }
    }

    uiState.editor?.let { editState ->
        ServerNodeEditorDialog(
            state = editState,
            onNameChange = onEditorNameChange,
            onUrlChange = onEditorUrlChange,
            onTokenChange = onEditorTokenChange,
            onTestConnection = onEditorTest,
            onConfirm = onEditorSave,
            onDismiss = onEditorDismiss,
        )
    }

    actionNode?.let { node ->
        EntityActionSheet(
            title = node.name,
            actions = listOf(
                SheetAction(
                    icon = AppIcons.Settings_Delete,
                    label = stringResource(DesignR.string.common_delete),
                    destructive = true,
                ) {
                    actionNode = null
                    onDeleteNode(node.id)
                },
            ),
            onDismiss = { actionNode = null },
        )
    }

    uiState.portEditor?.let { portState ->
        LocalServerPortDialog(
            state = portState,
            onPortChange = onPortTextChange,
            onConfirm = onSavePortEditor,
            onDismiss = onDismissPortEditor,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ServerNodesScreenPreview() {
    MioTheme {
        ServerNodesScreenContent(
            uiState = ServerNodesUiState(
                activeState = ActiveServerState(),
                localServer = com.mine.mio.core.domain.remote.LocalNodeServerState(rustEngineAvailable = true),
                nodes = listOf(
                    RemoteServerNode(id = "n1", name = "Windows 主机", baseUrl = "http://192.168.1.5:8765", hasToken = true, lastOsName = "Windows 11"),
                ),
            ),
            onBack = {},
            onAddClick = {},
            onEditClick = {},
            onSwitchLocal = {},
            onSwitchNode = {},
            onDeleteNode = {},
            onEditorNameChange = {},
            onEditorUrlChange = {},
            onEditorTokenChange = {},
            onEditorTest = {},
            onEditorSave = {},
            onEditorDismiss = {},
        )
    }
}
