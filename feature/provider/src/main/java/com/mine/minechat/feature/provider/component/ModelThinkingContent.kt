package com.mine.minechat.feature.provider.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.ThinkingLevel
import com.mine.minechat.core.model.defaultThinking
import com.mine.minechat.feature.provider.ModelEditUiState
import com.mine.minechat.feature.provider.R
import java.util.Locale

/**
 * 「思考字段」页签：模型级思考配置（模板 / 档位表 / 选中档 / 预览）。
 *
 * 协议由模型的 provider 类型决定（只读展示），因此这里**没有协议页签**；
 * `null` 草稿 = 跟随该协议默认，编辑后整包写入模型。非 CHAT 模型只显示提示，不参与请求。
 */
@Composable
internal fun ModelThinkingContent(
    state: ModelEditUiState,
    onThinkingChange: (ThinkingConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    val type = state.providerType ?: ProviderType.OpenAI
    val thinking = state.draft.thinking ?: type.defaultThinking()
    val levelNameFormat = stringResource(R.string.model_thinking_level_default_name)

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(bottom = Dimens.segmentTabClearance),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        ThinkingSectionCard {
            Text(
                text = stringResource(R.string.model_thinking_protocol, providerTypeName(type)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.model_thinking_live_hint),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.draft.type != ModelType.CHAT) {
            ThinkingSectionCard {
                Text(
                    text = stringResource(R.string.model_thinking_non_chat),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }
        ThinkingTemplateSection(
            template = thinking.template,
            onTemplateChange = { onThinkingChange(thinking.copy(template = it)) },
            onReset = { onThinkingChange(thinking.copy(template = type.defaultThinking().template)) },
        )
        ThinkingLevelsSection(
            levels = thinking.levels,
            selectedIndex = thinking.selectedIndex,
            onLabelChange = { index, value ->
                onThinkingChange(thinking.withLevel(index) { it.copy(label = value) })
            },
            onValueChange = { index, value ->
                onThinkingChange(thinking.withLevel(index) { it.copy(value = value) })
            },
            onSelect = { index -> onThinkingChange(thinking.withSelected(index)) },
            onAdd = {
                val levels = thinking.levels + ThinkingLevel(
                    String.format(Locale.getDefault(), levelNameFormat, thinking.levels.size + 1),
                    "",
                )
                onThinkingChange(thinking.copy(levels = levels, selectedIndex = levels.lastIndex))
            },
            onDelete = { index ->
                if (thinking.levels.size > 1 && index in thinking.levels.indices) {
                    val levels = thinking.levels.filterIndexed { i, _ -> i != index }
                    val selected = when {
                        thinking.selectedIndex >= levels.size -> levels.lastIndex
                        index < thinking.selectedIndex -> thinking.selectedIndex - 1
                        else -> thinking.selectedIndex
                    }
                    onThinkingChange(thinking.copy(levels = levels, selectedIndex = selected))
                }
            },
            onReset = {
                onThinkingChange(thinking.copy(levels = type.defaultThinking().levels, selectedIndex = 0))
            },
        )
        ThinkingSelectSection(
            labels = thinking.levels.map { it.label },
            selectedIndex = thinking.selectedIndex,
            onSelect = { index -> onThinkingChange(thinking.withSelected(index)) },
        )
        ThinkingPreviewSection(body = thinking.renderBody())
    }
}

/** 越界不动的单档改写。 */
private fun ThinkingConfig.withLevel(index: Int, transform: (ThinkingLevel) -> ThinkingLevel): ThinkingConfig =
    if (index !in levels.indices) this
    else copy(levels = levels.toMutableList().also { it[index] = transform(it[index]) })

/** 选中档：按当前档位表钳界；同值原样返回。 */
private fun ThinkingConfig.withSelected(index: Int): ThinkingConfig {
    val clamped = index.coerceIn(0, levels.lastIndex.coerceAtLeast(0))
    return if (clamped == selectedIndex) this else copy(selectedIndex = clamped)
}
