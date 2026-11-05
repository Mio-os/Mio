package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.DEFAULT_COMPRESS_KEEP_PERCENT
import com.mine.minechat.core.model.DEFAULT_COMPRESS_RATIO
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.feature.chat.R

// 输入胶囊弹窗的配置区（附件区下方，新配置项一律追加到这一区）：思考/参数/绑定/工具/压缩/记忆/子代理/执行模式各 tile。
// 会话级值读生效快照、写经分流；思考是模型级例外（值读当前模型、点档位写回模型）。展示层在 ConfigTiles。
@Composable
internal fun ConfigSection(
    // 生效配置快照（会话 config 优先，新聊天态回退助手当前值；null = 兜底展示）。
    config: SessionConfig?,
    // 当前模型级思考配置（模型页拥有；聊天面板只读展示 + 快捷切档）。
    thinking: ThinkingConfig,
    // 思考档位点选：写回当前模型（不是会话快照）。
    onThinkingLevelSelect: (Int) -> Unit = {},
    // 「参数」单击 → 右滑进温度 / Top-p 详情页。
    onParamsClick: () -> Unit = {},
    onBindingClick: () -> Unit,
    // 「工具」单击 → 右滑进工具详情页（默认本地工具页签，页内底部两页签切 MCP）。
    onToolsClick: () -> Unit,
    // 自动压缩弹窗的两个必填输入框（压缩比 / 保留比例）：两项都合法才回调。
    onCompressParamsChange: (ratio: Int, keepPercent: Int) -> Unit = { _, _ -> },
    // 「立即压缩」：压当前显示会话；未配压缩模型时弹窗内按钮禁用。
    onCompressNow: () -> Unit = {},
    // 会话记忆：点开本会话的记忆 sheet（现场卡 + 会话文件）。
    onMemoryClick: () -> Unit = {},
    // 子代理：点开本会话的子代理会话 sheet（真会话回放）。
    onSubagentClick: () -> Unit = {},
    // 执行模式：页内左滑进「执行模式」详情页。
    onRunModeClick: () -> Unit = {},
    // 当前父会话名下的直接子会话数；0 = 尚未有子代理。
    subagentCount: Int = 0,
    modifier: Modifier = Modifier,
) {
    var showThinkingDialog by rememberSaveable { mutableStateOf(false) }
    var showCompressDialog by rememberSaveable { mutableStateOf(false) }

    ConfigTiles(
        thinking = thinking,
        temperature = config?.temperature,
        topP = config?.topP,
        config = config,
        onThinkingClick = { showThinkingDialog = true },
        onSamplingClick = onParamsClick,
        onToolsClick = onToolsClick,
        onBindingClick = onBindingClick,
        onCompressClick = { showCompressDialog = true },
        onMemoryClick = onMemoryClick,
        onSubagentClick = onSubagentClick,
        onRunModeClick = onRunModeClick,
        subagentCount = subagentCount,
        modifier = modifier,
    )

    if (showThinkingDialog) {
        ThinkingLevelDialog(
            labels = thinking.levels.map { it.label },
            selectedIndex = thinking.selectedIndex,
            onSelect = onThinkingLevelSelect,
            onDismiss = { showThinkingDialog = false },
        )
    }
    if (showCompressDialog) {
        // modelReady：快照键直判（compressModelId 非空）≡ TaskModelResolver.compressModelId 口径（globalDefault 恒空）
        CompressDialog(
            ratio = config?.compressRatio ?: DEFAULT_COMPRESS_RATIO,
            keepPercent = config?.compressKeepPercent ?: DEFAULT_COMPRESS_KEEP_PERCENT,
            modelReady = config?.compressModelId?.isNotBlank() == true,
            onParamsChange = onCompressParamsChange,
            onCompressNow = onCompressNow,
            onDismiss = { showCompressDialog = false },
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun ConfigSectionPreview() {
    MineChatTheme {
        Column(
            modifier = Modifier.padding(Dimens.spacingL),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
        ) {
            ConfigSection(
                config = SessionConfig(
                    temperature = 0.7f,
                    topP = null,
                    presetId = "p1",
                    promptMode = PromptMode.PRESET,
                    localTools = listOf("moegirl"),
                    // 开着触发档 ⇒ 压缩 tile 显「触发 75% · 保留 30%」（第二个 Preview 走默认 = 关闭档那条文案）
                    compressTriggerPercent = 75,
                    compressKeepPercent = 30,
                ),
                thinking = ProviderType.OpenAI.defaultThinking().copy(selectedIndex = 3),
                onBindingClick = {},
                onToolsClick = {},
            )
            ConfigSection(
                config = null,
                thinking = ProviderType.Google.defaultThinking(),
                onBindingClick = {},
                onToolsClick = {},
            )
        }
    }
}
