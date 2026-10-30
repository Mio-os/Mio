package com.mine.minechat.feature.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.domain.task.TaskModelResolver
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.chatSelectable
import com.mine.minechat.core.model.forTypeOrDefault
import com.mine.minechat.core.model.providerTypeOf
import com.mine.minechat.feature.assistant.component.CompressSection
import com.mine.minechat.feature.assistant.component.CompressSetting
import com.mine.minechat.feature.assistant.component.ModelSettingSection
import com.mine.minechat.feature.assistant.component.ParamSettingSection
import org.koin.androidx.compose.koinViewModel

/**
 * 模型配置子页：三大分区——
 *  ·「模型设置」：聊天模型（对齐 MR 基础设定聊天模型块：左上标题 + 下方描述 + 宽胶囊；点击复用聊天页 ModelSelectSheet）
 *    + 压缩模型（上下文压缩用哪个模型，空 = 未配置 ⇒ 压缩整体不可用，方案 §3.1）
 *  ·「参数设置」：温度 / Top-p（值胶囊 + 密码锁滚轮，最上方「关闭」= 不传参）/ 思考（跳思考子页，值胶囊显当前档位）。
 * ·「上下文压缩」（用户令：自「参数设置」拆出独立分区，三项 = 压缩方式枚举居首
 *    〔手动 ⇔ trigger=OFF、自动 ⇔ trigger>0，存储派生不新增键〕+ 触发比例 + 保留比例，见 [CompressSection]）。
 *
 * 拆包史：④ B批拆包（分区 / 弹层宿主 / 胶囊 / 档位纯函数 → `component/AssistantModelConfigParts.kt`）；
 * 加压缩三行后再拆一次：**六个弹层宿主整体迁 `AssistantModelConfigSheets.kt`**，
 * 并把「哪个弹层开着」由六个 boolean 收成**一枚可空枚举** [ConfigSheet]——主件因此守住单 Composable 60 行闸
 * （六个 boolean 逐个搬进弹层宿主会拉出 12 个参数，且壳层留 100+ 行）。
 */
@Composable
fun AssistantModelConfigScreen(
    assistantId: String,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onThinkingClick: (String) -> Unit = {},
) {
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    val models by viewModel.models.collectAsStateWithLifecycle()
    val providers by viewModel.providers.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    // 弹层可选清单只留 CHAT；本页名字解析/压缩窗口判据仍吃全量 models
    //（已绑定的非聊天模型也要能显名、能算窗口）
    val chatModels = remember(models) { models.chatSelectable() }

    // 同一时刻至多一个弹层 ⇒ 一枚可空枚举即可，无需七个 boolean（见类 KDoc 的拆包说明）
    var openSheet by remember { mutableStateOf<ConfigSheet?>(null) }

    val a = assistant
    SettingsPage(title = stringResource(R.string.assistant_model_config), onBack = onBack) {
        if (a != null) {
            // 压缩模型一律经 TaskModelResolver 取（禁直读 compressModelId，方案 §3.1 铁律）；
            // 胶囊与「上下文压缩」分区的可用性判据共用这一处解析 ⇒ 两处显示不可能再各说各话
            val compressModelName = resolveModelName(models, TaskModelResolver.compressModelId(a))

            // ── 模型设置分区 ──
            ModelSettingSection(
                modelName = resolveModelName(models, a.modelId),
                compressModelName = compressModelName,
                onModelClick = { openSheet = ConfigSheet.Model },
                onCompressModelClick = { openSheet = ConfigSheet.CompressModel },
            )

            // ── 参数设置分区 ──
            // 思考值胶囊显示**当前协议那一份**的档位名：
            // 协议由本助手绑定的聊天模型解析，与思考子页默认停靠的页签、请求侧注入口径三处同源
            val thinkingLabel = a.thinking
                .forTypeOrDefault(providerTypeOf(a.modelId, models, providers))
                .selectedLabel()
            ParamSettingSection(
                temperature = a.temperature, topP = a.topP,
                thinkingLabel = thinkingLabel,
                onTemperatureClick = { openSheet = ConfigSheet.Temperature },
                onTopPClick = { openSheet = ConfigSheet.TopP },
                onThinkingClick = { onThinkingClick(assistantId) },
            )

            // ── 上下文压缩分区──
            CompressSection(
                compress = CompressSetting(
                    triggerPercent = a.compressTriggerPercent,
                    keepPercent = a.compressKeepPercent,
                    ratio = a.compressRatio,
                    // 分母 = 聊天模型的上下文窗口（不是压缩模型的）；找得到那行才谈得上百分比（方案 §3.4）
                    windowTokens = TaskModelResolver.chatWindowTokens(models.firstOrNull { it.id == a.modelId }),
                    // 与上面胶囊同源：胶囊显「未选择」时这里必须是「请先配置压缩模型」，反之亦然
                    modelReady = compressModelName != null,
                ),
                onModeClick = { openSheet = ConfigSheet.CompressMode },
                onTriggerClick = { openSheet = ConfigSheet.CompressTrigger },
                onKeepClick = { openSheet = ConfigSheet.CompressKeep },
                onRatioClick = { openSheet = ConfigSheet.CompressRatio },
            )
        }
    }

    AssistantModelConfigSheets(
        open = openSheet,
        assistant = a,
        models = chatModels,
        onClose = { openSheet = null },
        viewModel = viewModel,
    )
}

/** 模型配置页的七个弹层。 */
internal enum class ConfigSheet {
    Model, CompressModel, Temperature, TopP,
    CompressMode, CompressTrigger, CompressKeep, CompressRatio,
}

/** 解析当前绑定模型名（未设置 / 未找到则 null → 胶囊显示占位）。 */
private fun resolveModelName(models: List<ModelInfo>, modelId: String): String? =
    models.firstOrNull { it.id == modelId }?.name
