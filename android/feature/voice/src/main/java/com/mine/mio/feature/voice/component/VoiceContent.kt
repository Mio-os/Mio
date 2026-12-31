package com.mine.mio.feature.voice.component

import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.BrandIconType
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.EntityIcon
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.component.resolveProviderIconName
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.model.VoiceKind
import com.mine.mio.core.model.VoiceProfile
import com.mine.mio.feature.voice.R
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

@Composable
internal fun VoiceContent(
    kind: VoiceKind,
    profiles: List<VoiceProfile>,
    onProfileClick: (VoiceProfile) -> Unit,
    onDeleteRequest: (VoiceProfile) -> Unit,
) {
    var menuFor by remember { mutableStateOf<VoiceProfile?>(null) }
    VoiceProfileList(profiles, onProfileClick, onMoreClick = { menuFor = it })

    menuFor?.let { target ->
        EntityActionSheet(
            title = target.displayName,
            actions = listOf(
                SheetAction(
                    icon = LocalMioIconPack.current.resolve(MioIconKey.Delete),
                    label = stringResource(R.string.voice_delete),
                    destructive = true,
                    onClick = {
                        onDeleteRequest(target)
                        menuFor = null
                    },
                ),
            ),
            onDismiss = { menuFor = null },
        )
    }
}

@Composable
private fun VoiceProfileList(
    profiles: List<VoiceProfile>,
    onProfileClick: (VoiceProfile) -> Unit,
    onMoreClick: (VoiceProfile) -> Unit,
) {
    if (profiles.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.voice_empty),
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = MaterialTheme.mioBaselines.pageSideInset, end = MaterialTheme.mioBaselines.pageSideInset,
            top = LocalSettingsTabsTopInset.current + MaterialTheme.mioSpacing.l, bottom = MaterialTheme.mioBaselines.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
    ) {
        items(profiles, key = { it.id }) { profile ->
            val iconName = resolveProviderIconName(profile.displayName, profile.protocol.iconName())
            EntityCard(
                title = profile.displayName,
                subtitle = profileSubtitle(profile),
                badge = if (profile.enabled) stringResource(R.string.voice_in_use) else null,
                leading = { EntityIcon(name = iconName, type = BrandIconType.Provider) },
                // 点卡片 = 进配置页（启停开关在详情页内）
                onClick = { onProfileClick(profile) },
                onMore = { onMoreClick(profile) },
            )
        }
    }
}

// 卡片副标题：未填模型时显式显示「未选择模型」，避免列表气泡空副标题。
@Composable
private fun profileSubtitle(profile: VoiceProfile): String = buildList {
    when {
        profile.model.isNotBlank() -> add(profile.model)
        profile.requiresModel -> add(stringResource(R.string.voice_no_model))
        else -> add(profile.protocol.label)
    }
    if (profile.voice.isNotBlank()) add(profile.voice)
}.joinToString(" · ")
