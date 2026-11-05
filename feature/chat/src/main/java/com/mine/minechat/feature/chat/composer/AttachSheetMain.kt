package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.feature.chat.R

// 附件区私有尺寸（集中声明，design/claude/ui-rules.md §3.7）
private val attachButtonIconHozPadding = 32.dp
private val attachButtonIconVerPadding = 16.dp
private val attachButtonLabelGap = 2.dp
private val attachButtonCornerRadius = 8.dp
private val attachSheetHozPadding = 16.dp
private val attachButtonGap = 16.dp
private val configSectionTopGap = 14.dp
private val attachSheetBottomSpace = 12.dp

// 配置弹窗主格栅页：附件区（拍照/图库/文件三按钮）+ 配置区七块（思考/参数/工具/记忆/子代理/绑定/压缩）。
@Composable
internal fun AttachSheetMain(
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onFile: () -> Unit,
    thinking: ThinkingConfig,
    onThinkingLevelSelect: (Int) -> Unit = {},
    effectiveConfig: SessionConfig?,
    subagentCount: Int,
    onParamsClick: () -> Unit,
    onCompressParamsChange: (targetTokens: Int, keepPercent: Int) -> Unit,
    onCompressNow: () -> Unit,
    onBindingClick: () -> Unit,
    onToolsClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onSubagentClick: () -> Unit,
    onRunModeClick: () -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        // 附件区：常用操作，恒在最上方
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = attachSheetHozPadding),
            horizontalArrangement = Arrangement.spacedBy(attachButtonGap, Alignment.CenterHorizontally),
        ) {
            AttachButton(
                icon = AppIcons.Composer_Camera,
                label = stringResource(R.string.chat_attach_camera),
                onClick = onCamera,
            )
            AttachButton(
                icon = AppIcons.Composer_Image,
                label = stringResource(R.string.chat_attach_gallery),
                onClick = onGallery,
            )
            AttachButton(
                icon = AppIcons.Composer_File,
                label = stringResource(R.string.chat_attach_file),
                onClick = onFile,
            )
        }
        // 配置区：附件区下方，新配置项一律往这里追加
        ConfigSection(
            config = effectiveConfig,
            thinking = thinking,
            onThinkingLevelSelect = onThinkingLevelSelect,
            onParamsClick = onParamsClick,
            onCompressParamsChange = onCompressParamsChange,
            onCompressNow = onCompressNow,
            onBindingClick = onBindingClick,
            onToolsClick = onToolsClick,
            onMemoryClick = onMemoryClick,
            onSubagentClick = onSubagentClick,
            onRunModeClick = onRunModeClick,
            subagentCount = subagentCount,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = attachSheetHozPadding)
                .padding(top = configSectionTopGap),
        )
        Spacer(Modifier.navigationBarsPadding().height(attachSheetBottomSpace))
    }
}

// 附件按钮：上方图标方框 + 下方文字。
@Composable
private fun AttachButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(attachButtonCornerRadius))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .wrapContentWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(attachButtonLabelGap),
    ) {
        // 背景对齐下方 ConfigTile：同用 surfaceBright、去掉 tonalElevation
        Surface(color = MaterialTheme.colorScheme.surfaceBright, shape = RoundedCornerShape(attachButtonCornerRadius)) {
            Box(
                Modifier.padding(
                    horizontal = attachButtonIconHozPadding,
                    vertical = attachButtonIconVerPadding,
                ),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(text = label, style = MaterialTheme.typography.bodySmall)
    }
}
