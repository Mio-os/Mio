package com.mine.mio.feature.imagegen

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.R as DesignR
import com.mine.mio.core.designsystem.component.BrandIconType
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.component.resolveProviderIconName
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.model.generation.AdvancedImageProfile
import com.mine.mio.core.model.generation.AdvancedImageProtocol
import com.mine.mio.feature.imagegen.component.ImageProfileTemplateSheet
import org.koin.androidx.compose.koinViewModel
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
fun AdvancedImageProfilesScreen(onEdit: (String) -> Unit, vm: AdvancedImageProfilesViewModel = koinViewModel()) {
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val snackbar = rememberAppSnackbarState()
    LaunchedEffect(vm) { vm.events.collect { snackbar.show(it) } }
    var menuFor by remember { mutableStateOf<AdvancedImageProfile?>(null) }
    var deleteFor by remember { mutableStateOf<AdvancedImageProfile?>(null) }
    ProfileList(profiles, status, onEdit, onMore = { menuFor = it })
    menuFor?.let { target ->
        EntityActionSheet(
            title = target.name,
            actions = listOf(
                SheetAction(
                    icon = LocalMioIconPack.current.resolve(MioIconKey.Delete),
                    label = stringResource(DesignR.string.common_delete),
                    destructive = true,
                    onClick = { menuFor = null; deleteFor = target },
                ),
            ),
            onDismiss = { menuFor = null },
        )
    }
    deleteFor?.let { target ->
        ConfirmDeleteDialog(
            title = "删除「${target.name}」？",
            message = "已有绑定将失效，不影响简单模型和已生成图片。",
            onDismiss = { deleteFor = null },
            onConfirm = { deleteFor = null; vm.delete(target.id) {} },
        )
    }
}

@Composable
fun ImageProfileTemplateDialog(vm: AdvancedImageProfilesViewModel, onCreate: (String) -> Unit) {
    val choosing by vm.choosingTemplate.collectAsStateWithLifecycle()
    if (choosing) ImageProfileTemplateSheet({ vm.selectTemplate(it, onCreate) }, vm::closeTemplates)
}

@Composable
private fun ProfileList(
    rows: List<AdvancedImageProfile>?,
    status: String?,
    onEdit: (String) -> Unit,
    onMore: (AdvancedImageProfile) -> Unit,
) {
    if (rows.isNullOrEmpty()) {
        Column(modifier = Modifier.fillMaxSize()) {
            status?.let {
                Text(
                    text = it,
                    modifier = Modifier.padding(
                        start = MaterialTheme.mioBaselines.pageSideInset,
                        end = MaterialTheme.mioBaselines.pageSideInset,
                        top = LocalSettingsTabsTopInset.current + MaterialTheme.mioSpacing.s,
                    ),
                )
            }
            EmptyStateHint(
                text = if (rows == null) "正在读取配置…" else "暂无",
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = MaterialTheme.mioBaselines.pageSideInset, end = MaterialTheme.mioBaselines.pageSideInset,
            top = LocalSettingsTabsTopInset.current + MaterialTheme.mioSpacing.l, bottom = MaterialTheme.mioBaselines.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        modifier = Modifier.fillMaxSize(),
    ) {
        status?.let { message ->
            item(key = "status") { Text(message) }
        }
        items(rows, key = { it.id }) { profile ->
            val template = ImageProfileTemplate.forProtocol(profile.protocol)
            val modelLabel = if (profile.protocol == AdvancedImageProtocol.COMFYUI) {
                profile.wireId
            } else {
                profile.wireId.ifBlank { "未选择模型" }
            }
            val subtitle = listOf(template.title, modelLabel, profile.aspectRatio)
                .filter { it.isNotBlank() }.joinToString(" · ")
            val iconName = resolveProviderIconName(profile.name, template.iconName)
            EntityCard(
                title = profile.name,
                subtitle = subtitle,
                leading = { EntityIcon(name = iconName, type = BrandIconType.Provider) },
                onClick = { onEdit(profile.id) },
                onMore = { onMore(profile) },
            )
        }
    }
}

@Preview
@Composable
private fun ProfileListPreview() = ProfileList(emptyList(), null, {}, {})
