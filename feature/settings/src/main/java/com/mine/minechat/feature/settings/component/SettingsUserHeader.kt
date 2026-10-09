package com.mine.minechat.feature.settings.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AvatarCircle
import com.mine.minechat.core.designsystem.component.UserProfileSharedKeys
import com.mine.minechat.core.designsystem.component.sharedElementTransition
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.UserProfile
import org.koin.compose.koinInject

// 用户头尺寸（私有集中，ui-rules §3.7；本组件无第二消费方）
private val UserAvatarSize = 52.dp          // 头像直径（2026-09-25 用户拍板加大：40→52，取 48–56 区间中值）
private val UserRowVerticalPadding = 4.dp   // 整行纵向内距：扩大点击热区，不加视觉分量

/**
 * 设置页顶部用户头（2026-09-24 自 chat 抽屉底部 UserBar 迁入，用户拍板「移植」）：
 * 左头像右名称一行，整行点击进入用户资料页；**无分区**——不套 CardGroup、不给标题，
 * 摆在设置滚动列第一个、「通用设置」之前（见 SettingsScreen）。
 *
 * 头像经 [UserProfileSharedKeys] 与资料页（feature/userprofile）配对做共享元素转场
 * （**2026-09-25 用户拍板：名称退出共享**，只有头像飞）；
 * 桥接作用域挂在 app 壳的 home entry（2026-09-24 随源端迁移，SharedTransitionBridge 自
 * chat entry 挪到 home entry）——本组件只挂转场修饰符，作用域缺失（@Preview）自动回退无操作。
 *
 * 数据自取 [SettingsRepository].userProfile（DataStore 流，与旧 UserBar 同款），不进
 * SettingsViewModel：它与设置页业务态（颜色模式）无共享状态，保持自包含免两边耦合；
 * 首帧值走 `userProfileSnapshot()` 同步镜像快照而非 `UserProfile()` 默认值（2026-10-09
 * 转场首帧闪兜底字母根治，见 core:datastore ProfileMirror）。
 */
@Composable
fun SettingsUserHeader(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settingsRepository = koinInject<SettingsRepository>()
    // initialValue = 首帧同步快照（非 UserProfile() 默认值）：本页头是头像共享元素的**目标端**之一，
    // nav3 SinglePane 下从资料页返回时它整体重新组合（本组件无 VM/saveable 兜底）⇒ 用默认值起步
    // 会让飞行体飞着「Mine」的兜底首字母「M」（DataStore 异步首读至少晚一帧，见 ProfileMirror KDoc）
    val profile by settingsRepository.userProfile
        .collectAsStateWithLifecycle(initialValue = remember { settingsRepository.userProfileSnapshot() })
    SettingsUserHeaderRow(profile = profile, onClick = onClick, modifier = modifier)
}

/** 无状态行本体：头像（整元素飞行）+ 名称（普通文字，不再参与共享转场），拆出供 @Preview。 */
@Composable
private fun SettingsUserHeaderRow(
    profile: UserProfile,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = UserRowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarCircle(
            text = profile.name.trim().take(1).ifEmpty { "M" },
            image = profile.avatar.takeIf { it.isNotBlank() },
            size = UserAvatarSize,
            modifier = Modifier.sharedElementTransition(UserProfileSharedKeys.avatar),
        )
        Text(
            text = profile.name,
            style = MaterialTheme.typography.titleMedium,
            // 显式 onSurface（2026-09-25）：home 页签宿主链无 Surface，不写 color 会继承
            // LocalContentColor 出厂默认纯黑（暗色模式下名称变黑）——旧 chat 抽屉靠
            // ModalNavigationDrawer 的 Surface 兜底，迁出后必须自带令牌（同 HomeDashboard 惯例）。
            color = MaterialTheme.colorScheme.onSurface,
            // 名称与头像间距 spacingM(12)→spacingL(16)：2026-09-25 随头像加大同步放宽
            modifier = Modifier.padding(start = Dimens.spacingL),
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun SettingsUserHeaderPreview() {
    MineChatTheme {
        SettingsUserHeaderRow(
            profile = UserProfile(name = "Mine"),
            onClick = {},
            modifier = Modifier.padding(Dimens.spacingL),
        )
    }
}
