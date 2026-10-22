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
import com.mine.minechat.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.minechat.core.domain.task.TaskModelResolver
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.DEFAULT_COMPRESS_KEEP_PERCENT
import com.mine.minechat.core.model.DEFAULT_COMPRESS_TARGET_TOKENS
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.core.model.forTypeOrDefault
import com.mine.minechat.feature.chat.R

// 配置区私有尺寸（集中声明，design/claude/ui-rules.md §3.7）
private val configTileGap = 10.dp   // 并排两块之间 / 两行之间

/**
 * 输入胶囊弹窗的配置区（附件区下方；**以后所有新配置项一律追加到这一区**）：
 * 四块紧凑 [ConfigTile]（单行，各 48dp）——**思考 / 工具并排一行，绑定与压缩各独占整宽一行**：
 *  - 思考：值显当前档名，点击弹居中弹窗（滑条 = designsystem 公共 ThinkingLevelSlider，与助手思考子页同源一致，
 *    见 ConfigDialogs.kt）直切档位（即时写库不关弹窗），「详细」跳思考子页；
 *  - 绑定：值 = **注入模式优先**（B5：SIMPLE 显「绑定不生效」/ PRESET 显载荷来源短值），
 *    点击开本会话「提示词注入模式」sheet（会话级三选 + 去助手绑定页；B5 前是直跳助手绑定页）；
 *  - 工具：值显启用工具总数（本地 + MCP），点击弹居中弹窗一行两胶囊「本地工具 / MCP」→ 直跳助手对应纯开关页；
 *  - 自动压缩（2026-09-27 加，第 4 块）：值显「触发 75% · 保留 30%」（关档显「自动压缩已关闭」），
 *    点击弹居中弹窗改**摘要目标与保留比例**两个必填输入框（见 [CompressDialog]）；
 *    压缩模型 / 触发比例是**助手级完整配置**，只在助手「模型配置」页，本弹窗是快捷入口（两面写同一行，方案 §3.5）。
 *  - 会话记忆（2026-10-20 加，第 5 块·整宽行）：值显「现场卡 · 本会话文件」，点击先收弹窗再弹
 *    会话记忆 sheet（[SessionMemorySheet]）——与模型图标同属面板里的**会话级**项（M3 后演进三级同构第三级）。
 * 跳转型点击由外层 AttachSheet 统一先收弹窗再导航；数据全部来自当前助手
 * （[assistant] 为 null 时按默认配置展示、点击不导航由外层守卫）。
 *
 * 2026-09-22 用户拍板改版：原为三张独立 `CardGroup` 全宽行卡（`ListItem` 两行档 ~72dp×3 + 间隔 = 236dp，
 * 用户判「身体太宽」），现改紧凑块（48dp×2 行 + 间隔 = 106dp，压缩 55%）。
 * **绑定之所以不并排**：摘要「预设 · 世界书 · 正则」在三等分宽（约 100dp）下必被省略成「预设 · 世界…」，
 * 故独占整宽一行；思考（「关闭」）与工具（「3 个工具」）值短，并排无截断。
 * **压缩同样独占整宽**（2026-09-27）：值「触发 75% · 保留 30%」比工具值长，三等分宽下截断更甚，
 * 且它自带一个弹窗入口——与绑定同属「整宽行」，不与「并排两短值」混排。
 */
@Composable
internal fun ConfigSection(
    assistant: Assistant?,
    /** 当前生效协议（思考配置按协议各存一份，2026-10-13）；null = 协议未知 ⇒ 按 OpenAI 口径兜底。 */
    providerType: ProviderType? = null,
    /** 会话级注入模式覆盖（B5，绑定 tile 值用；null = 未覆盖 ⇒ 跟随助手）。 */
    sessionPromptMode: PromptMode? = null,
    onThinkingSelect: (Int) -> Unit,
    onThinkingMoreClick: () -> Unit,
    onBindingClick: () -> Unit,
    onLocalToolsClick: () -> Unit,
    onMcpClick: () -> Unit,
    /** 自动压缩弹窗的两个必填输入框（摘要目标 / 保留比例）：**两项都合法才回调**，见 [CompressDialog]。 */
    onCompressParamsChange: (targetTokens: Int, keepPercent: Int) -> Unit = { _, _ -> },
    /** 「立即压缩」（阶段 4）：压当前显示会话；未配压缩模型时弹窗内按钮禁用（见 [CompressDialog]）。 */
    onCompressNow: () -> Unit = {},
    /** 会话记忆（M3 后演进·三级同构第三级）：点开本会话的记忆 sheet（现场卡 + 会话文件）。 */
    onMemoryClick: () -> Unit = {},
    /** 子代理（工具异步 T4）：点开本会话的子代理会话 sheet（真会话回放）。 */
    onSubagentClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // 思考 = **当前协议那一份**（缺配置回退该协议默认；协议未知按 OpenAI 口径，与请求侧兜底同源）
    val type = providerType ?: ProviderType.OpenAI
    val thinking = assistant?.thinking?.forTypeOrDefault(type) ?: type.defaultThinking()
    var showThinkingDialog by rememberSaveable { mutableStateOf(false) }
    var showToolsDialog by rememberSaveable { mutableStateOf(false) }
    var showCompressDialog by rememberSaveable { mutableStateOf(false) }

    ConfigTiles(
        thinking = thinking,
        assistant = assistant,
        sessionPromptMode = sessionPromptMode,
        onThinkingClick = { showThinkingDialog = true },
        onToolsClick = { showToolsDialog = true },
        onBindingClick = onBindingClick,
        onCompressClick = { showCompressDialog = true },
        onMemoryClick = onMemoryClick,
        onSubagentClick = onSubagentClick,
        modifier = modifier,
    )

    if (showThinkingDialog) {
        ThinkingLevelDialog(
            labels = thinking.levels.map { it.label },
            selectedIndex = thinking.selectedIndex,
            onSelect = onThinkingSelect,
            onMore = {
                showThinkingDialog = false
                onThinkingMoreClick()
            },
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
        CompressDialog(
            targetTokens = assistant?.compressTargetTokens ?: DEFAULT_COMPRESS_TARGET_TOKENS,
            keepPercent = assistant?.compressKeepPercent ?: DEFAULT_COMPRESS_KEEP_PERCENT,
            modelReady = assistant?.let { TaskModelResolver.compressModelId(it).isNotBlank() } == true,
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
    assistant: Assistant?,
    sessionPromptMode: PromptMode?,
    onThinkingClick: () -> Unit,
    onToolsClick: () -> Unit,
    onBindingClick: () -> Unit,
    onCompressClick: () -> Unit,
    onMemoryClick: () -> Unit,
    onSubagentClick: () -> Unit,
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
                    assistant = assistant,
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
                value = stringResource(R.string.chat_config_subagent_value),
                onClick = onSubagentClick,
                modifier = Modifier.weight(1f),
            )
        }
        ConfigTile(
            icon = AppIcons.Assistant_TavernBinding,
            title = stringResource(R.string.chat_config_binding),
            // 值 = 模式优先（B5）：SIMPLE 显「绑定不生效」；PRESET 显载荷来源（助手绑定 / 内置默认）。
            // 全名与三件套细节在注入模式 sheet / 助手绑定页，tile 只保短值。
            value = bindingModeValue(assistant, sessionPromptMode),
            onClick = onBindingClick,
        )
        ConfigTile(
            icon = AppIcons.Settings_ContextCompress,
            title = stringResource(R.string.chat_config_compress),
            value = compressSummary(
                triggerPercent = assistant?.compressTriggerPercent ?: 0,
                keepPercent = assistant?.compressKeepPercent ?: DEFAULT_COMPRESS_KEEP_PERCENT,
                off = stringResource(R.string.chat_config_compress_trigger_off),
                format = stringResource(R.string.chat_config_compress_value_percent),
            ),
            onClick = onCompressClick,
        )
    }
}

/**
 * 绑定 tile 值 = 注入模式优先（B5，路线唯一权威 → st-boundary.md §1 第 5 条）：
 *  - SIMPLE ⇒「普通提示 · 绑定不生效」（绑定可保存但不消费，D5）；
 *  - PRESET ⇒ 载荷来源短值：「预设 · 助手绑定」/「预设 · 内置默认」（具体名在 sheet/绑定页）。
 * 生效模式合并（覆盖 → 助手 → SIMPLE）只经 [PromptRouteResolver]，本处不自算。
 */
@Composable
private fun bindingModeValue(assistant: Assistant?, sessionPromptMode: PromptMode?): String {
    val effective = PromptRouteResolver.effectiveMode(
        sessionPromptMode,
        assistant?.promptMode ?: PromptMode.DEFAULT,
    )
    return if (effective == PromptMode.PRESET) {
        if (assistant?.presetId.isNullOrBlank()) stringResource(R.string.chat_config_binding_builtin)
        else stringResource(R.string.chat_config_binding_preset_bound)
    } else {
        stringResource(R.string.chat_config_binding_simple)
    }
}

/** 工具摘要：启用工具总数 = 本地工具组数 + MCP server 勾选数；0 =「未启用工具」。 */
private fun toolsSummary(assistant: Assistant?, countFormat: String, none: String): String {
    val count = (assistant?.localTools?.size ?: 0) + (assistant?.enabledMcpTools?.size ?: 0)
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
                assistant = Assistant(
                    id = "a1", name = "默认助手", avatar = "", systemPrompt = "",
                    modelId = "m1",
                    // 思考按协议各一份：这里给 OpenAI 那份（当前协议 = OpenAI），选中「高」档
                    thinking = mapOf(ProviderType.OpenAI to ThinkingConfig(selectedIndex = 3)),
                    presetId = "p1",
                    referencedWorldBookIds = listOf("w1"),
                    localTools = listOf("moegirl"),
                    // 开着触发档 ⇒ 压缩 tile 显「触发 75% · 保留 30%」（第二个 Preview 走默认 = 关闭档那条文案）
                    compressTriggerPercent = 75,
                    compressKeepPercent = 30,
                ),
                providerType = ProviderType.OpenAI,
                onThinkingSelect = {},
                onThinkingMoreClick = {},
                onBindingClick = {},
                onLocalToolsClick = {},
                onMcpClick = {},
            )
            ConfigSection(
                assistant = null,
                providerType = ProviderType.Google,
                onThinkingSelect = {},
                onThinkingMoreClick = {},
                onBindingClick = {},
                onLocalToolsClick = {},
                onMcpClick = {},
            )
        }
    }
}