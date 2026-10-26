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
import com.mine.minechat.core.model.DEFAULT_COMPRESS_TARGET_TOKENS
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.forTypeOrDefault
import com.mine.minechat.feature.chat.R

/**
 * 输入胶囊弹窗的配置区（附件区下方；**以后所有新配置项一律追加到这一区**；#47 快照制——
 * 全部值读**会话 config 生效快照**，写经分流〔会话快照 / 新聊天态直写助手〕）：
 *  - 思考：值显当前协议档名（快照 thinking），点击弹滑条直切档位（即时写库不关弹窗）；
 *  - 采样（2026-10-26 进会话私有配置层）：值显「温度 x · Top-p y」（null 显「关闭」），点击弹两输入框；
 *  - 绑定：值 = **注入模式优先**（SIMPLE 显「绑定不生效」/ PRESET 显绑定来源短值），
 *    点击开本会话「提示词注入」sheet（两选 + 本会话预设 + 助手绑定页〔出厂值〕）；
 *  - 工具：值显快照勾组总数（本地 + MCP），点击弹「本地工具 / MCP」→ 跳会话版开关页；
 *  - 自动压缩：值显快照「触发 75% · 保留 30%」（关档显「自动压缩已关闭」），点击弹两必填输入框；
 *  - 会话记忆 / 子代理：值恒「本会话」语（记忆 sheet / 子代理 sheet）。
 * 跳转型点击由外层 AttachSheet 统一先收弹窗再导航；[config] = 生效快照（null 按协议默认/出厂兜底展示）。
 * 展示层在 [ConfigTiles]（2026-10-26 拆出守单 .kt 300 硬门，本件只留状态 + 四个弹窗宿主）。
 */
@Composable
internal fun ConfigSection(
    /** 生效配置快照（#47：会话 config 优先，新聊天态回退助手当前值；null = 兜底展示）。 */
    config: SessionConfig?,
    /** 当前生效协议（思考配置按协议各存一份，2026-10-13）；null = 协议未知 ⇒ 按 OpenAI 口径兜底。 */
    providerType: ProviderType? = null,
    onThinkingSelect: (Int) -> Unit,
    onBindingClick: () -> Unit,
    onLocalToolsClick: () -> Unit,
    onMcpClick: () -> Unit,
    /** 自动压缩弹窗的两个必填输入框（摘要目标 / 保留比例）：**两项都合法才回调**，见 [CompressDialog]。 */
    onCompressParamsChange: (targetTokens: Int, keepPercent: Int) -> Unit = { _, _ -> },
    /** 采样弹窗（温度 / Top-p）：**两项都合法才回调**；null = 关闭（该键不进请求体），见 [SamplingDialog]。 */
    onSamplingChange: (temperature: Float?, topP: Float?) -> Unit = { _, _ -> },
    /** 「立即压缩」：压当前显示会话；未配压缩模型时弹窗内按钮禁用（见 [CompressDialog]）。 */
    onCompressNow: () -> Unit = {},
    /** 会话记忆：点开本会话的记忆 sheet（现场卡 + 会话文件）。 */
    onMemoryClick: () -> Unit = {},
    /** 子代理：点开本会话的子代理会话 sheet（真会话回放）。 */
    onSubagentClick: () -> Unit = {},
    /** 当前父会话名下的直接子会话数；0 = 尚未有子代理。 */
    subagentCount: Int = 0,
    modifier: Modifier = Modifier,
) {
    // 思考 = 快照里**当前协议那一份**（缺配置回退该协议默认；协议未知按 OpenAI 口径，与请求侧兜底同源）
    val type = providerType ?: ProviderType.OpenAI
    val thinking = config?.thinking?.forTypeOrDefault(type) ?: type.defaultThinking()
    var showThinkingDialog by rememberSaveable { mutableStateOf(false) }
    var showToolsDialog by rememberSaveable { mutableStateOf(false) }
    var showCompressDialog by rememberSaveable { mutableStateOf(false) }
    var showSamplingDialog by rememberSaveable { mutableStateOf(false) }

    ConfigTiles(
        thinking = thinking,
        temperature = config?.temperature,
        topP = config?.topP,
        config = config,
        onThinkingClick = { showThinkingDialog = true },
        onSamplingClick = { showSamplingDialog = true },
        onToolsClick = { showToolsDialog = true },
        onBindingClick = onBindingClick,
        onCompressClick = { showCompressDialog = true },
        onMemoryClick = onMemoryClick,
        onSubagentClick = onSubagentClick,
        subagentCount = subagentCount,
        modifier = modifier,
    )

    if (showThinkingDialog) {
        ThinkingLevelDialog(
            labels = thinking.levels.map { it.label },
            selectedIndex = thinking.selectedIndex,
            onSelect = onThinkingSelect,
            onDismiss = { showThinkingDialog = false },
        )
    }
    if (showToolsDialog) {
        ToolsChooserDialog(
            onLocalTools = {
                showToolsDialog = false
                onLocalToolsClick()
            },
            onMcp = {
                showToolsDialog = false
                onMcpClick()
            },
            onDismiss = { showToolsDialog = false },
        )
    }
    if (showSamplingDialog) {
        SamplingDialog(
            temperature = config?.temperature,
            topP = config?.topP,
            onParamsChange = onSamplingChange,
            onDismiss = { showSamplingDialog = false },
        )
    }
    if (showCompressDialog) {
        // modelReady：快照键直判（compressModelId 非空）≡ TaskModelResolver.compressModelId 口径（globalDefault 恒空）
        CompressDialog(
            targetTokens = config?.compressTargetTokens ?: DEFAULT_COMPRESS_TARGET_TOKENS,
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
                    // 思考按协议各一份：这里给 OpenAI 那份（当前协议 = OpenAI），选中「高」档
                    thinking = mapOf(ProviderType.OpenAI to ThinkingConfig(selectedIndex = 3)),
                    temperature = 0.7f,
                    topP = null,
                    presetId = "p1",
                    promptMode = PromptMode.PRESET,
                    localTools = listOf("moegirl"),
                    // 开着触发档 ⇒ 压缩 tile 显「触发 75% · 保留 30%」（第二个 Preview 走默认 = 关闭档那条文案）
                    compressTriggerPercent = 75,
                    compressKeepPercent = 30,
                ),
                providerType = ProviderType.OpenAI,
                onThinkingSelect = {},
                onBindingClick = {},
                onLocalToolsClick = {},
                onMcpClick = {},
            )
            ConfigSection(
                config = null,
                providerType = ProviderType.Google,
                onThinkingSelect = {},
                onBindingClick = {},
                onLocalToolsClick = {},
                onMcpClick = {},
            )
        }
    }
}
