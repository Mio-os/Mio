package com.mine.minechat.feature.globalconfig.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.SegmentTabRow
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.TabContentTransition
import com.mine.minechat.core.designsystem.component.tabContentTransform
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.globalconfig.GlobalConfigUiState
import com.mine.minechat.feature.globalconfig.R

/** 底部页签文案（顺序即页序，2026-10-27 用户令分类：模型配置 / 注入绑定 / 功能绑定）。 */
private val GlobalConfigTabs = listOf(
    R.string.global_config_tab_model,
    R.string.global_config_tab_inject,
    R.string.global_config_tab_feature,
)

/**
 * 全局配置页内容（无状态，只收 `state` + [GlobalConfigActions]）：
 * 顶栏折叠骨架 [SettingsPage] + 一行说明 + **底部药丸页签 [SegmentTabRow]（公共件，满 3 一窗不滑）**——
 * 页签间 `AnimatedContent` 整幅衔接推（TabContentTransition.Slide，工具详情页同款先例）+ 默认 SizeTransform
 * 高度动画；三个页签体见 [GlobalModelTab] / [GlobalInjectTab] / [GlobalFeatureTab]。
 *
 * 顶栏右上**无动作**（2026-10-27 用户令撤「恢复出厂」）：全局种子就是出厂默认本身，
 * 不存在「更出厂的厂」可恢复——进去是什么、默认值就是什么。
 */
@Composable
internal fun GlobalConfigContent(
    state: GlobalConfigUiState,
    onBack: () -> Unit,
    actions: GlobalConfigActions,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    SettingsPage(
        title = stringResource(R.string.global_config_title),
        onBack = onBack,
        bottomBar = {
            SegmentTabRow(
                tabs = GlobalConfigTabs.map { stringResource(it) },
                selected = tab,
                onSelect = { tab = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = Dimens.pageSideInset)
                    .padding(bottom = Dimens.segmentTabBottomMargin),
            )
        },
    ) {
        Text(
            text = stringResource(R.string.global_config_caption),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Dimens.spacingS),
        )
        AnimatedContent(
            targetState = tab,
            // 转场 = 公共 Slide（左右滑逐字同其他页面）+ **尺寸瞬切**（2026-10-27 用户令「跟其他页面一样」）：
            // AnimatedContent 默认 SizeTransform 会把容器高度在两页签间收放——弹窗宿主里那正是拍板要的
            // 「随内容撑高/降矮」，但本页是整页滚动宿主且三页签高度差极大，收放被放大成主视觉、
            // 盖过滑动观感。这里压掉尺寸动画：高度一拍到位，只留纯左右滑。
            transitionSpec = {
                tabContentTransform(TabContentTransition.Slide)
                    .using(SizeTransform { _, _ -> snap() })
            },
            contentAlignment = Alignment.TopStart,
            label = "globalConfigTab",
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds(),
        ) { current ->
            when (current) {
                0 -> GlobalModelTab(state = state, actions = actions)
                1 -> GlobalInjectTab(state = state, actions = actions)
                else -> GlobalFeatureTab(state = state, actions = actions)
            }
        }
    }
}

@Preview(showBackground = true, heightDp = 1400)
@Composable
private fun GlobalConfigContentPreview() {
    MineChatTheme {
        GlobalConfigContent(
            state = GlobalConfigUiState(
                config = SessionConfig(
                    temperature = 0.7f,
                    topP = 1f,
                    compressTriggerPercent = 75,
                    compressKeepPercent = 30,
                    compressTargetTokens = 1200,
                ),
            ),
            onBack = {},
            actions = GlobalConfigActions(),
        )
    }
}
