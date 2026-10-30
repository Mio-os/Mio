package com.mine.minechat.feature.globalconfig.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.globalconfig.GlobalConfigUiState
import com.mine.minechat.feature.globalconfig.R

/** 底部页签文案。 */
private val GlobalConfigTabs = listOf(
    R.string.global_config_tab_model,
    R.string.global_config_tab_inject,
    R.string.global_config_tab_feature,
)

/**
 * 全局配置页内容（无状态，只收 `state` + [GlobalConfigActions]）：
 * **真·左右翻页器**——
 * 三页签 = HorizontalPager：手指横拖跟手、松手按物理回弹/吸附，点底部药丸 = 动画翻页；
 * **视口高度恒定**（模型配置页高 / 注入绑定页矮不再产生任何收放动画），每页签各自独立竖滚。
 * ⚠ 本页全为行卡 + 弹层选值、**无多行输入框**——Pager 横向仲裁不与任何框内竖滚相争
 * （含 CursorFollowTextField 的页面禁用 swipeable，见骨架 KDoc / McpServerDetail 收编史）。
 * 说明行随页滚动（属页内容，与页签体一起横滑——「纸」语义）。
 *
 * 顶栏右上**无动作**：全局种子就是出厂默认本身，
 * 不存在「更出厂的厂」可恢复——进去是什么、默认值就是什么。
 */
@Composable
internal fun GlobalConfigContent(
    state: GlobalConfigUiState,
    onBack: () -> Unit,
    actions: GlobalConfigActions,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    SettingsTabsPage(
        title = stringResource(R.string.global_config_title),
        onBack = onBack,
        tabs = GlobalConfigTabs.map { stringResource(it) },
        selectedTab = tab,
        onTabSelect = { tab = it },
        horizontalPadding = true,
        swipeable = true,
    ) { page ->
        GlobalConfigTabPage(page = page, state = state, actions = actions)
    }
}

/**
 * 单页签体：weight(1f) 竖滚列（骨架悬浮药丸 ⇒ 底距 [Dimens.segmentTabClearance] 避让规则）+ 页签分区。
 * 滚动位置由 Pager 的页级状态持有，翻走再翻回不丢。**页首说明行已撤**（用户令
 * 「这些提示全都不要」）——顶部只留 spacingS 呼吸位。
 */
@Composable
private fun ColumnScope.GlobalConfigTabPage(
    page: Int,
    state: GlobalConfigUiState,
    actions: GlobalConfigActions,
) {
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = Dimens.spacingS)
            .padding(bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        when (page) {
            0 -> GlobalModelTab(state = state, actions = actions)
            1 -> GlobalInjectTab(state = state, actions = actions)
            else -> GlobalFeatureTab(state = state, actions = actions)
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
                    compressKeepPercent = 40,
                    compressRatio = 30,
                ),
            ),
            onBack = {},
            actions = GlobalConfigActions(),
        )
    }
}
