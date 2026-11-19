package com.mine.minechat.feature.voice.component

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
import com.mine.minechat.core.designsystem.component.BrandIconType
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.component.resolveProviderIconName
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.feature.voice.R

@Composable
internal fun VoiceContent(
    kind: VoiceKind,
    profiles: List<VoiceProfile>,
    onProfileClick: (VoiceProfile) -> Unit,
    onToggleEnabled: (VoiceProfile) -> Unit,
    onDeleteRequest: (VoiceProfile) -> Unit,
) {
    var menuFor by remember { mutableStateOf<VoiceProfile?>(null) }
    VoiceProfileList(kind, profiles, onProfileClick, onMoreClick = { menuFor = it })

    menuFor?.let { target ->
        EntityActionSheet(
            title = target.displayName,
            actions = listOf(
                // 启用开关：菜单项显示目标状态
                SheetAction(
                    icon = AppIcons.Settings_Check,
                    label = stringResource(
                        if (target.enabled) R.string.voice_disable else R.string.voice_enable,
                    ),
                    onClick = {
                        onToggleEnabled(target)
                        menuFor = null
                    },
                ),
                SheetAction(
                    icon = AppIcons.Settings_Delete,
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
    kind: VoiceKind,
    profiles: List<VoiceProfile>,
    onProfileClick: (VoiceProfile) -> Unit,
    onMoreClick: (VoiceProfile) -> Unit,
) {
    if (profiles.isEmpty()) {
        EmptyStateHint(
            text = stringResource(R.string.voice_empty, kind.name),
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Dimens.pageSideInset, end = Dimens.pageSideInset,
            top = Dimens.spacingL, bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        items(profiles, key = { it.id }) { profile ->
            val iconName = resolveProviderIconName(profile.displayName, profile.protocol.iconName())
            EntityCard(
                title = profile.displayName,
                subtitle = profileSubtitle(profile),
                leading = { EntityIcon(name = iconName, type = BrandIconType.Provider) },
                // 点卡片 = 进配置页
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
    if (profile.enabled) add(stringResource(R.string.voice_in_use))
}.joinToString(" · ")
