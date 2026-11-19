package com.mine.minechat.feature.imagegen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.generation.AdvancedImageProfile
import com.mine.minechat.feature.imagegen.component.ImageProfileTemplateSheet
import org.koin.androidx.compose.koinViewModel

@Composable
fun AdvancedImageProfilesScreen(onEdit: (String) -> Unit, vm: AdvancedImageProfilesViewModel = koinViewModel()) {
    val profiles by vm.profiles.collectAsStateWithLifecycle(null)
    val status by vm.status.collectAsStateWithLifecycle()
    Column {
        status?.let { Text(it) }
        ProfileList(profiles, onEdit)
    }
}

@Composable
fun ImageProfileTemplateDialog(vm: AdvancedImageProfilesViewModel, onCreate: (String) -> Unit) {
    val choosing by vm.choosingTemplate.collectAsStateWithLifecycle()
    if (choosing) ImageProfileTemplateSheet({ vm.selectTemplate(it, onCreate) }, vm::closeTemplates)
}

@Composable
private fun ProfileList(rows: List<AdvancedImageProfile>?, onEdit: (String) -> Unit) {
    if (rows.isNullOrEmpty()) {
        EmptyStateHint(
            text = if (rows == null) "正在读取配置…" else "暂无图片生成配置，点击右上角 + 新建",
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
            val template = ImageProfileTemplate.forProtocol(profile.protocol)
            val subtitle = listOf(template.title, profile.wireId, profile.aspectRatio)
                .filter { it.isNotBlank() }.joinToString(" · ")
            EntityCard(title = profile.name, subtitle = subtitle,
                onClick = { onEdit(profile.id) })
        }
    }
}

@Preview
@Composable
private fun ProfileListPreview() = ProfileList(emptyList()) {}
