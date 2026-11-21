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
import com.mine.minechat.core.designsystem.component.EntityIcon
import com.mine.minechat.core.designsystem.component.UserProfileSharedKeys
import com.mine.minechat.core.designsystem.component.entityAvatarStyle
import com.mine.minechat.core.designsystem.component.sharedElementTransition
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.UserProfile
import org.koin.compose.koinInject

// 用户头尺寸（私有集中）
private val UserAvatarSize = 52.dp          // 头像直径
private val UserRowVerticalPadding = 4.dp   // 整行纵向内距：扩大点击热区

// 设置页顶部用户头：左头像右名称一行，整行进用户资料页；无分区，不套 CardGroup
// 头像与资料页做共享元素转场（只有头像飞）；数据自取 userProfile 流，首帧走同步镜像快照
@Composable
fun SettingsUserHeader(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settingsRepository = koinInject<SettingsRepository>()
    // initialValue = 首帧同步快照（非默认值）：转场飞行体重组时避免闪兜底首字母
    val profile by settingsRepository.userProfile
        .collectAsStateWithLifecycle(initialValue = remember { settingsRepository.userProfileSnapshot() })
    SettingsUserHeaderRow(profile = profile, onClick = onClick, modifier = modifier)
}

// 无状态行本体：头像（共享元素飞行）+ 名称，拆出供 @Preview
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
        EntityIcon(
            name = profile.name.trim().take(1).ifEmpty { "M" },
            image = profile.avatar.takeIf { it.isNotBlank() },
            style = entityAvatarStyle(UserAvatarSize),
            modifier = Modifier.sharedElementTransition(UserProfileSharedKeys.avatar),
        )
        Text(
            text = profile.name,
            style = MaterialTheme.typography.titleMedium,
            // 显式 onSurface：宿主链无 Surface，须自带颜色令牌
            color = MaterialTheme.textColors.primary,
            // 名称与头像间距 16dp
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
