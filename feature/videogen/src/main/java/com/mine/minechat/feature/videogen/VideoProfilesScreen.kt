package com.mine.minechat.feature.videogen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.generation.VideoProfile
import com.mine.minechat.core.model.generation.VideoProtocol
import com.mine.minechat.feature.videogen.component.VideoProfileTemplateSheet
import org.koin.androidx.compose.koinViewModel

@Composable
fun VideoProfilesScreen(onEdit: (String) -> Unit, vm: VideoProfilesViewModel = koinViewModel()) {
    val profiles by vm.profiles.collectAsStateWithLifecycle(null)
    ProfileList(profiles, onEdit)
}

@Composable
fun VideoProfileTemplateDialog(vm: VideoProfilesViewModel, onCreate: (VideoProtocol) -> Unit) {
    val choosing by vm.choosingTemplate.collectAsStateWithLifecycle()
    if (choosing) VideoProfileTemplateSheet({ vm.selectTemplate(it, onCreate) }, vm::closeTemplates)
}

@Composable
private fun ProfileList(rows: List<VideoProfile>?, onEdit: (String) -> Unit) {
    if (rows.isNullOrEmpty()) {
        EmptyStateHint(
            text = if (rows == null) "正在读取配置…" else "暂无",
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = Dimens.pageSideInset, end = Dimens.pageSideInset,
            top = Dimens.spacingL, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(rows, key = { it.id }) { profile ->
            val template = VideoProfileTemplate.forProtocol(profile.protocol)
            val detail = if (profile.baseUrl.isBlank()) "待填写独立 API 地址和 API Key" else "${profile.wireId} · ${profile.aspectRatio}"
            val subtitle = "${template.title} · $detail"
            EntityCard(title = profile.name, subtitle = subtitle,
                onClick = { onEdit(profile.id) })
        }
    }
}

@Preview
@Composable
private fun ProfileListPreview() = ProfileList(emptyList()) {}
