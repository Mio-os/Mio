package com.mine.minechat.feature.voice.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.EntityCard
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.VoiceKind
import com.mine.minechat.core.model.VoiceProfile
import com.mine.minechat.feature.voice.R
import com.mine.minechat.feature.voice.VoiceUiState
import com.mine.minechat.feature.voice.component.VoiceTargetForTab

// 语音配置页内容：页签（合成/识别）+ EntityCard 列表；按副本自己的 animatedTab 取列表，
// 供页签切换动画期间离场/进场页各读各的数据。
@Composable
internal fun VoiceContent(
    state: VoiceUiState,
    onBack: () -> Unit,
    onAddClick: (VoiceKind) -> Unit,
    onProfileClick: (VoiceProfile) -> Unit,
    onToggleEnabled: (VoiceProfile) -> Unit,
    onDeleteRequest: (VoiceProfile) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menuFor by remember { mutableStateOf<VoiceProfile?>(null) }
    val kind = VoiceTargetForTab(tab)

    SettingsTabsPage(
        title = stringResource(R.string.voice_title),
        onBack = onBack,
        tabs = listOf(
            stringResource(R.string.voice_tts_section),
            stringResource(R.string.voice_asr_section),
        ),
        selectedTab = tab,
        onTabSelect = { tab = it },
        topBarActions = {
            IconButton(onClick = { onAddClick(kind) }) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = stringResource(R.string.voice_add),
                )
            }
        },
        bottomBarLeading = {},
        bottomBarTrailing = {},
    ) { animatedTab ->
        // 这一份副本自己的方向
        val pageKind = VoiceTargetForTab(animatedTab)
        VoiceProfileList(
            profiles = state.profilesOf(pageKind),
            onProfileClick = onProfileClick,
            onMoreClick = { menuFor = it },
        )
    }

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

// 单页签列表体：空态用 EmptyStateHint；条数少，用 verticalScroll + Column。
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
    androidx.compose.foundation.layout.Column(
        modifier = Modifier
            .fillMaxWidth()
            // 骨架无框：水平边距自管（在滚动容器外，静态收口）
            .padding(horizontal = Dimens.pageSideInset)
            .verticalScroll(rememberScrollState())
            .padding(bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        profiles.forEach { profile ->
            EntityCard(
                title = profile.displayName,
                subtitle = profileSubtitle(profile),
                // 点卡片 = 进配置页
                onClick = { onProfileClick(profile) },
                onMore = { onMoreClick(profile) },
            )
        }
    }
}

// 卡片副标题：模型名 + 无密钥标注 + 启用中标注。
@Composable
private fun profileSubtitle(profile: VoiceProfile): String = buildList {
    add(profile.model)
    if (profile.apiKey.isBlank()) add(stringResource(R.string.voice_no_api_key))
    if (profile.voice.isNotBlank()) add(profile.voice)
    if (profile.enabled) add(stringResource(R.string.voice_in_use))
}.joinToString(" · ")
