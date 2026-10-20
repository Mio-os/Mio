package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarState
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons

// 顶栏（返回键）固定高度
private val SettingsTopBarHeight = 56.dp
// 大标题折叠区高度：展开时在返回栏下方多出这块，折叠时归零
private val SettingsLargeTitleExtra = 44.dp

/**
 * 设置类页面的折叠顶栏状态。折叠偏移取负（0 → -LargeTitleExtra），
 * 若取正值，TopAppBarState 内部 coerceIn(heightOffsetLimit, 0) 会得到空区间直接崩溃。
 */
@Composable
fun rememberSettingsTopAppBarState(): TopAppBarState {
    val density = LocalDensity.current
    return rememberTopAppBarState(
        initialHeightOffsetLimit = -with(density) { SettingsLargeTitleExtra.toPx() },
    )
}

/**
 * 设置页面统一折叠顶栏：返回栏 + 折叠渐显的小标题，下方大标题随上滑收进返回栏。
 * 背景用 surfaceContainer（页面底色），与 MR 的 LargeFlexibleTopAppBar 观感一致。
 * [leadingActions] = 返回键右侧、小标题左侧的槽（记忆页「沉淀历史」左侧钮，2026-10-20）。
 */
@Composable
fun SettingsCollapsingTopBar(
    title: String,
    onBack: () -> Unit,
    topAppBarState: TopAppBarState,
    actions: @Composable RowScope.() -> Unit = {},
    leadingActions: @Composable RowScope.() -> Unit = {},
) {
    val collapsedFraction = topAppBarState.collapsedFraction
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .statusBarsPadding(),
    ) {
        // 返回栏：返回键 + 左侧动作钮 + 折叠后渐显的小标题
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(SettingsTopBarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = AppIcons.Back,
                    contentDescription = stringResource(R.string.settings_back),
                )
            }
            leadingActions()
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.alpha(collapsedFraction),
            )
            Spacer(modifier = Modifier.weight(1f))
            actions()
        }
        // 大标题区：随折叠高度收紧，标题渐隐
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(SettingsLargeTitleExtra * (1f - collapsedFraction)),
            contentAlignment = Alignment.BottomStart,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier
                    .padding(start = 20.dp, bottom = 6.dp)
                    .alpha(1f - collapsedFraction),
            )
        }
    }
}