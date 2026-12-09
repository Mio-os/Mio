package com.mine.mio.feature.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.domain.task.TaskModelResolver
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.chatSelectable
import com.mine.mio.feature.assistant.component.CompressSection
import com.mine.mio.feature.assistant.component.CompressSetting
import com.mine.mio.feature.assistant.component.ModelSettingSection
import org.koin.androidx.compose.koinViewModel

// 模型配置子页：模型设置 / 上下文压缩两分区，弹层宿主在 AssistantModelConfigSheets；采样已归模型级（#70 D11）。
// fallback = 详情页快照（点击瞬间随路由送入），组合期种进 VM——首帧即终态，load() 到场以库真值接管。
@Composable
fun AssistantModelConfigScreen(
    assistantId: String,
    fallback: Assistant? = null,
    viewModel: AssistantEditViewModel = koinViewModel(),
    onBack: () -> Unit = {},
) {
    // 首帧兜底（先于 collect）：快照组合期一次种进 VM
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    val models by viewModel.models.collectAsStateWithLifecycle()
    LaunchedEffect(assistantId) { viewModel.load(assistantId) }

    // 弹层可选清单只留 CHAT；名字解析/窗口判据仍吃全量 models
    val chatModels = remember(models) { models.chatSelectable() }

    // 同一时刻至多一个弹层 ⇒ 一枚可空枚举即可（模型选择不走此态：行内锚定菜单住 ModelSettingSection）
    var openSheet by remember { mutableStateOf<ConfigSheet?>(null) }

    val a = assistant
    SettingsPage(title = stringResource(R.string.assistant_model_config), onBack = onBack) {
        if (a != null) {
            // 压缩模型留空时默认复用当前聊天模型
            val effectiveCompressModelId = TaskModelResolver.compressModelId(a).ifBlank { a.modelId }
            val effectiveCompressModelName = resolveModelName(models, effectiveCompressModelId)

            // ── 模型设置分区 ──
            ModelSettingSection(
                models = chatModels,
                selectedModel = remember(models, a.modelId) { models.firstOrNull { it.id == a.modelId } },
                currentModelId = a.modelId,
                onModelSelect = viewModel::onModelSelect,
            )

            // ── 上下文压缩分区──
            CompressSection(
                compress = CompressSetting(
                    precompactPercent = a.compressPrecompactPercent,
                    triggerPercent = a.compressTriggerPercent,
                    keepPercent = a.compressKeepPercent,
                    ratio = a.compressRatio,
                    // 分母 = 聊天模型的上下文窗口（不是压缩模型的）
                    windowTokens = TaskModelResolver.chatWindowTokens(models.firstOrNull { it.id == a.modelId }),
                    modelReady = effectiveCompressModelName != null,
                ),
                onPrecompactClick = { openSheet = ConfigSheet.CompressPrecompact },
                onTriggerClick = { openSheet = ConfigSheet.CompressTrigger },
                onKeepClick = { openSheet = ConfigSheet.CompressKeep },
                onRatioClick = { openSheet = ConfigSheet.CompressRatio },
            )
        }
    }

    AssistantModelConfigSheets(
        open = openSheet,
        assistant = a,
        onClose = { openSheet = null },
        viewModel = viewModel,
    )
}

// 模型配置页的弹层目标态（模型选择已迁行内菜单，只剩压缩四弹层）。
internal enum class ConfigSheet {
    CompressPrecompact, CompressTrigger, CompressKeep, CompressRatio,
}

// 解析当前绑定模型名（未设置 / 未找到则 null → 胶囊显示占位）。
private fun resolveModelName(models: List<ModelInfo>, modelId: String): String? =
    models.firstOrNull { it.id == modelId }?.name
