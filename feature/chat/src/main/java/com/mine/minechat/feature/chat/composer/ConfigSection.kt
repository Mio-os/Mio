package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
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

// 配置区私有尺寸（集中声明，design/claude/ui-rules.md §3.7）
private val configTileGap = 10.dp   // 并排两块之间 / 两行之间

/**
 * 输入胶囊弹窗的配置区（附件区下方；**以后所有新配置项一律追加到这一区**；#47 快照制——
 * 四块值全读**会话 config 生效快照**，写经分流〔会话快照 / 新聊天态直写助手〕）：
 *  - 思考：值显当前协议档名（快照 thinking），点击弹滑条直切档位（即时写库不关弹窗），「详细」跳思考子页；
 *  - 绑定：值 = **注入模式优先**（SIMPLE 显「绑定不生效」/ PRESET 显绑定来源短值），
 *    点击开本会话「提示词注入」sheet（两选 + 本会话预设 + 助手绑定页〔出厂值〕）；
 *  - 工具：值显快照勾组总数（本地 + MCP），点击弹「本地工具 / MCP」→ 跳助手对应开关页（出厂值）；
 *  - 自动压缩：值显快照「触发 75% · 保留 30%」（关档显「自动压缩已关闭」），点击弹两必填输入框。
 *  - 会话记忆 / 子代理：值恒「本会话」语（记忆 sheet / 子代理 sheet）。
 * 跳转型点击由外层 AttachSheet 统一先收弹窗再导航；[config] = 生效快照（null 按协议默认/出厂兜底展示）。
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

    ConfigTiles(
        thinking = thinking,
        config = config,
        onThinkingClick = { showThinkingDialog = true },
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

/** 配置区展示层（纯渲染，无状态）：思考 / 工具并排一行 + 记忆/子代理并排 + 绑定 / 压缩各整宽一行，同构 [ConfigTile]。 */
@Composable
private fun ConfigTiles(
    thinking: ThinkingConfig,
    config: SessionConfig?,
    onThinkingClick: () -> Unit,
    onToolsClick: () -> Unit,
    onBindingClick: () -> Unit,
    onCompressClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onSubagentClick: () -> Unit,
    subagentCount: Int,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(configTileGap),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(configTileGap)) {
            ConfigTile(
                icon = AppIcons.Model_Thinking,
                title = stringResource(R.string.chat_config_thinking),
                value = thinking.selectedLabel()
                    .ifEmpty { stringResource(R.string.chat_config_thinking_off) },
                onClick = onThinkingClick,
                modifier = Modifier.weight(1f),
            )
            ConfigTile(
                icon = AppIcons.Settings_Tools,
                title = stringResource(R.string.chat_config_tools),
                value = toolsSummary(
                    config = config,
                    countFormat = stringResource(R.string.chat_config_tools_count),
                    none = stringResource(R.string.chat_config_tools_none),
                ),
                onClick = onToolsClick,
                modifier = Modifier.weight(1f),
            )
        }
        // 会话级对（2026-10-22 用户拍板）：记忆在思考下方、子代理在工具下方——第二行并排
        Row(horizontalArrangement = Arrangement.spacedBy(configTileGap)) {
            ConfigTile(
                icon = AppIcons.Settings_Memory,
                title = stringResource(R.string.chat_config_memory),
                value = stringResource(R.string.chat_config_memory_value),
                onClick = onMemoryClick,
                modifier = Modifier.weight(1f),
            )
            ConfigTile(
                icon = AppIcons.Agent,
                title = stringResource(R.string.chat_config_subagent),
                value = if (subagentCount > 0) {
                    stringResource(R.string.chat_config_subagent_count, subagentCount)
                } else {
                    stringResource(R.string.chat_config_subagent_value)
                },
                onClick = onSubagentClick,
                modifier = Modifier.weight(1f),
            )
        }
        ConfigTile(
            icon = AppIcons.Assistant_TavernBinding,
            title = stringResource(R.string.chat_config_binding),
            // 值 = 模式优先（#47 快照）：SIMPLE 显「绑定不生效」；PRESET 显绑定来源（已绑定 / 内置默认）。
            // 全名与三件套细节在注入模式 sheet / 助手绑定页，tile 只保短值。
            value = bindingModeValue(config),
            onClick = onBindingClick,
        )
        ConfigTile(
            icon = AppIcons.Settings_ContextCompress,
            title = stringResource(R.string.chat_config_compress),
            value = compressSummary(
                triggerPercent = config?.compressTriggerPercent ?: 0,
                keepPercent = config?.compressKeepPercent ?: DEFAULT_COMPRESS_KEEP_PERCENT,
                off = stringResource(R.string.chat_config_compress_trigger_off),
                format = stringResource(R.string.chat_config_compress_value_percent),
            ),
            onClick = onCompressClick,
        )
    }
}

/**
 * 绑定 tile 值 = 注入模式优先（路线唯一权威 → st-boundary.md §1 第 5 条；#47 快照）：
 *  - SIMPLE ⇒「普通提示 · 绑定不生效」（绑定可保存但不消费，D5）；
 *  - PRESET ⇒ 载荷来源短值：「预设 · 已绑定」/「预设 · 内置默认」（具体名在 sheet/绑定页）。
 */
@Composable
private fun bindingModeValue(config: SessionConfig?): String {
    val mode = config?.promptMode ?: PromptMode.DEFAULT
    return if (mode == PromptMode.PRESET) {
        if (config?.presetId?.isNotBlank() == true) stringResource(R.string.chat_config_binding_preset_bound)
        else stringResource(R.string.chat_config_binding_builtin)
    } else {
        stringResource(R.string.chat_config_binding_simple)
    }
}

/** 工具摘要：启用工具总数 = 快照勾组（本地工具组数 + MCP server 勾选数）；0 =「未启用工具」。 */
private fun toolsSummary(config: SessionConfig?, countFormat: String, none: String): String {
    val count = (config?.localTools?.size ?: 0) + (config?.enabledMcpTools?.size ?: 0)
    return if (count > 0) String.format(countFormat, count) else none
}

/**
 * 自动压缩摘要：触发档关着（`0`）⇒「自动压缩已关闭」，否则「触发 75% · 保留 30%」。
 *
 * ⚠ **本块不显示 token 换算**（与助手页不同）：配置栏不加载模型列表 ⇒ 拿不到分母（方案 §3.4），
 * 分母缺失（聊天模型行不存在）的情形由「立即压缩」被拦时的提示兜（§3.6）；这里只显两个百分比。
 */
private fun compressSummary(triggerPercent: Int, keepPercent: Int, off: String, format: String): String =
    if (triggerPercent <= 0) off else String.format(format, triggerPercent, keepPercent)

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