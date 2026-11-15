package com.mine.minechat.feature.tools

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.plugin.InstalledPlugin
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.feature.tools.component.McpServerEditorDialog
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.koin.androidx.compose.koinViewModel


@Composable
internal fun PluginActionDialogs(
    plugins: List<InstalledPlugin>,
    menuTarget: InstalledPlugin?,
    deleteTarget: InstalledPlugin?,
    onMenuDismiss: () -> Unit,
    onDeleteRequest: (InstalledPlugin) -> Unit,
    onDeleteDismiss: () -> Unit,
    onUninstall: (String) -> Unit,
) {
    // 插件三点动作弹层：取列表实时项（防捕获的旧快照失效）；唯一动作 = 卸载
    menuTarget?.let { target ->
        val plugin = plugins.firstOrNull { it.manifest.id == target.manifest.id } ?: target
        EntityActionSheet(
            title = plugin.manifest.name,
            actions = listOf(
                SheetAction(
                    icon = AppIcons.Settings_Delete,
                    label = stringResource(R.string.tools_plugin_uninstall),
                    destructive = true,
                    onClick = {
                        onDeleteRequest(plugin)
                    },
                ),
            ),
            onDismiss = { onMenuDismiss() },
        )
    }
    deleteTarget?.let { plugin ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.tools_plugin_uninstall),
            message = stringResource(R.string.tools_plugin_uninstall_confirm, plugin.manifest.name),
            onDismiss = { onDeleteDismiss() },
            onConfirm = {
                onUninstall(plugin.manifest.id)
                onDeleteDismiss()
            },
        )
    }
}
