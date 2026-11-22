package com.mine.minechat.feature.videogen

import com.mine.minechat.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.R as DesignR
import com.mine.minechat.core.designsystem.component.BrandIconType
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.component.resolveProviderIconName
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.generation.VideoProfile
import com.mine.minechat.core.model.generation.VideoProtocol
import com.mine.minechat.feature.videogen.component.VideoProfileTemplateSheet
import org.koin.androidx.compose.koinViewModel

@Composable
fun VideoProfilesScreen(onEdit: (String) -> Unit, vm: VideoProfilesViewModel = koinViewModel()) {
    val profiles by vm.profiles.collectAsStateWithLifecycle(null)
    val status by vm.status.collectAsStateWithLifecycle()
    var menuFor by remember { mutableStateOf<VideoProfile?>(null) }
    var deleteFor by remember { mutableStateOf<VideoProfile?>(null) }
    Column {
        status?.let { Text(it) }
        ProfileList(profiles, onEdit, onMore = { menuFor = it })
    }
    menuFor?.let { target ->
        EntityActionSheet(
            title = target.name,
            actions = listOf(
                SheetAction(
                    icon = AppIcons.Settings_Delete,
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
            message = "已有绑定将失效，已保存的视频可以继续播放。",
            onDismiss = { deleteFor = null },
            onConfirm = { deleteFor = null; vm.delete(target.id) {} },
        )
    }
}

@Composable
fun VideoProfileTemplateDialog(vm: VideoProfilesViewModel, onCreate: (String) -> Unit) {
    val choosing by vm.choosingTemplate.collectAsStateWithLifecycle()
    if (choosing) VideoProfileTemplateSheet({ vm.selectTemplate(it, onCreate) }, vm::closeTemplates)
}

@Composable
private fun ProfileList(
    rows: List<VideoProfile>?,
    onEdit: (String) -> Unit,
    onMore: (VideoProfile) -> Unit,
) {
    if (rows.isNullOrEmpty()) {
        EmptyStateHint(
            text = if (rows == null) "正在读取配置…" else "暂无",
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = Dimens.pageSideInset, end = Dimens.pageSideInset,
            top = LocalSettingsTabsTopInset.current + Dimens.spacingL, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(rows, key = { it.id }) { profile ->
            val template = VideoProfileTemplate.forProtocol(profile.protocol)
            val modelLabel = if (profile.protocol == VideoProtocol.COMFYUI) {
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
private fun ProfileListPreview() = ProfileList(emptyList(), {}, {})
