package com.mine.minechat.feature.imagegen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.generation.AdvancedImageProfile
import org.koin.androidx.compose.koinViewModel

@Composable
fun AdvancedImageProfilesScreen(onEdit: (String?) -> Unit, vm: AdvancedImageProfilesViewModel = koinViewModel()) {
    val profiles by vm.profiles.collectAsStateWithLifecycle(null)
    ProfileList(profiles, onEdit)
}

@Composable
private fun ProfileList(rows: List<AdvancedImageProfile>?, onEdit: (String?) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS), modifier = Modifier.fillMaxSize()) {
        item { Button(onClick = { onEdit(null) }) { Text("新建高级图片配置") } }
        if (rows.isNullOrEmpty()) item { Text(if (rows == null) "正在读取配置…" else "尚无高级配置。通用模型中的 IMAGE 不会出现在这里。") }
        items(rows.orEmpty(), key = { it.id }) { profile ->
            EntityCard(title = profile.name, subtitle = "Gemini · ${profile.wireId} · ${profile.aspectRatio}",
                onClick = { onEdit(profile.id) })
        }
    }
}

@Preview
@Composable
private fun ProfileListPreview() = ProfileList(emptyList()) {}
