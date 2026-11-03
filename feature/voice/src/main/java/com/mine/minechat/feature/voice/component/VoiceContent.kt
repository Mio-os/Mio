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

/**
 * 语音配置页内容（与**提供商列表页同构**）。
 *
 * ## 布局
 *
 * ```
 * 语音                        [ + ]     ← 顶栏右上加号 = 新建（当前页签的方向）
 * [ ●空 ]  ┌ 语音合成 │ 语音识别 ┐  [ ●空 ]   ← 底部药丸页签（两侧圆暂空）
 *          └──────────────────┘
 *    ┌────────────────────────────┐
 *    │ 硅基流动-中文女声          ⋮ │   ← EntityCard + 三点
 *    │ OpenAI 兼容 · CosyVoice2   │
 *    └────────────────────────────┘
 * ```
 *
 * 每个卡片 = 一条可挂载的语音配置。三点 → 删除（将来加「编辑」「设为默认」）。
 *
 * ## 数据按页签可寻址
 *
 * 内容回调的 `animatedTab` 是**该副本自己的页签字号**（离场副本拿旧值、进场副本拿新值）。
 * 若两页都读「当前页签」这一单一投影，离场那页会在点击瞬间被换成新页签数据，
 * 表现为内容原地蒸发/冒出后才滑空动画。故这里用 `animatedTab` 取各自列表。
 */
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
        horizontalPadding = true,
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
        // 这一份副本自己的方向（骨架契约，见函数 KDoc）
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
                // 启用开关（用户令 2026-11-03）：菜单项显示**目标状态**——当前启用 ⇒ 显示「未启用」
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

/**
 * 单页签的列表体。
 *
 * 空态用公共 [EmptyStateHint]（§3.8：整页列表空态双轴居中，文案带下一步动作）。
 * 列表用 `verticalScroll + Column` 而不是 LazyColumn——条数是个位数量级，
 * 且骨架的页签体本身已提供滚动上下文，再叠 LazyColumn 是同向嵌套（必崩）。
 */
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
            .verticalScroll(rememberScrollState())
            .padding(bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
    ) {
        profiles.forEach { profile ->
            EntityCard(
                title = profile.displayName,
                subtitle = profileSubtitle(profile),
                // 点卡片 = 进配置页（与提供商列表同构：卡片进详情，三点管危操作）
                onClick = { onProfileClick(profile) },
                onMore = { onMoreClick(profile) },
            )
        }
    }
}

/**
 * 卡片副标题：模型名 + 是否已配密钥 + 启用标注。
 *
 * 显示模型名而不是 baseUrl——用户更关心「这条配的是哪个模型」；
 * `apiKey` 为空时标注「无密钥」（自建服务常常不鉴权，不是错误，但要让人看出来）；
 * **启用中**时追加「使用中」（用户令 2026-11-03：正在使用的那条要一眼看得出来）。
 */
@Composable
private fun profileSubtitle(profile: VoiceProfile): String = buildList {
    add(profile.model)
    if (profile.apiKey.isBlank()) add(stringResource(R.string.voice_no_api_key))
    if (profile.voice.isNotBlank()) add(profile.voice)
    if (profile.enabled) add(stringResource(R.string.voice_in_use))
}.joinToString(" · ")
