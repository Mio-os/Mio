package com.mine.mio.feature.provider.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.PlainToggleRow
import com.mine.mio.core.designsystem.component.SegmentedChoiceRow
import com.mine.mio.core.designsystem.component.SheetDetailSection
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.AuthStyle
import com.mine.mio.core.model.DialectPresetSpec
import com.mine.mio.core.model.DialectProfile
import com.mine.mio.core.model.MaxTokensField
import com.mine.mio.core.model.PromptCacheRetention
import com.mine.mio.core.model.PromptCacheTtl
import com.mine.mio.core.model.ProtocolDialectPatch
import com.mine.mio.core.model.ProviderCatalogGenerated
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.ServerStateMode
import com.mine.mio.core.model.SystemRoleMode
import com.mine.mio.core.model.ThinkingSummariesMode
import com.mine.mio.core.model.parseStoredDialectPatch
import com.mine.mio.core.model.validateStrictDialectPatchJson
import com.mine.mio.feature.provider.R
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@OptIn(ExperimentalSerializationApi::class)
private val dialectPatchEncoder = Json {
    encodeDefaults = false
    explicitNulls = false
}

private val PresetCardCorner = 10.dp

internal fun dialectPresetsFor(protocol: ProviderType): List<DialectPresetSpec> =
    ProviderCatalogGenerated.dialectPresets.filter { it.protocol == protocol }

internal fun encodeDialectPatchJson(patch: ProtocolDialectPatch): String {
    val encoded = dialectPatchEncoder.encodeToString(patch)
    return if (encoded == "{}") "" else encoded
}

// 内联可折叠「高级协议方言」区（对齐桌面端 DialectProfileEditor，严守严格 JSON 契约）。
@Composable
internal fun DialectProfileSection(
    protocol: ProviderType,
    protocolConfig: String,
    onProtocolConfigChange: (String) -> Unit,
) {
    var expanded by rememberSaveable(protocol) { mutableStateOf(false) }
    val presets = remember(protocol) { dialectPresetsFor(protocol) }
    val defaultPresetId = ProviderCatalogGenerated.protocolMeta[protocol]?.defaultPresetId.orEmpty()
    val invalidJson = remember(protocolConfig) {
        protocolConfig.isNotBlank() && validateStrictDialectPatchJson(protocolConfig).isFailure
    }
    val patch = remember(protocolConfig) { parseStoredDialectPatch(protocolConfig) }
    val effective = remember(protocol, patch) {
        DialectProfile.defaultFor(protocol).applyPatch(patch)
    }
    val activePresetId = patch.presetId?.trim()?.takeIf { it.isNotEmpty() } ?: defaultPresetId
    val activePreset = presets.firstOrNull { it.id == activePresetId } ?: presets.firstOrNull()
    val summaryLabel = when {
        invalidJson -> stringResource(R.string.provider_dialect_invalid)
        protocolConfig.isBlank() -> stringResource(R.string.provider_dialect_default_badge)
        activePreset != null -> activePreset.label
        else -> stringResource(R.string.provider_dialect_custom_badge)
    }

    fun updatePatch(transform: (ProtocolDialectPatch) -> ProtocolDialectPatch) {
        onProtocolConfigChange(encodeDialectPatchJson(transform(patch)))
    }

    SheetDetailSection(
        title = stringResource(R.string.provider_dialect_section),
        actionLabel = stringResource(
            if (expanded) R.string.provider_dialect_collapse else R.string.provider_dialect_expand,
        ),
        onAction = { expanded = !expanded },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.provider_dialect_current_label),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.textColors.secondary,
            )
            Text(
                text = summaryLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = if (invalidJson) MaterialTheme.colorScheme.error else MaterialTheme.textColors.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (expanded) {
            if (invalidJson) {
                Text(
                    text = stringResource(R.string.provider_dialect_invalid_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            PresetSelectorList(
                presets = presets,
                selectedId = activePresetId,
                onSelect = { nextId ->
                    if (nextId == defaultPresetId) {
                        onProtocolConfigChange("")
                    } else {
                        onProtocolConfigChange(encodeDialectPatchJson(ProtocolDialectPatch(presetId = nextId)))
                    }
                },
            )

            ProtocolSpecificDialectControls(
                protocol = protocol,
                effective = effective,
                onUpdate = ::updatePatch,
            )

            if (protocolConfig.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = { onProtocolConfigChange("") }) {
                        Text(stringResource(R.string.provider_dialect_reset))
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetSelectorList(
    presets: List<DialectPresetSpec>,
    selectedId: String,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        Text(
            text = stringResource(R.string.provider_dialect_preset_label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.secondary,
        )
        presets.forEach { preset ->
            val selected = preset.id == selectedId
            Surface(
                shape = RoundedCornerShape(PresetCardCorner),
                color = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                border = BorderStroke(
                    width = 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(preset.id) },
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = preset.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.textColors.primary,
                    )
                    Text(
                        text = preset.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.textColors.secondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProtocolSpecificDialectControls(
    protocol: ProviderType,
    effective: DialectProfile,
    onUpdate: ((ProtocolDialectPatch) -> ProtocolDialectPatch) -> Unit,
) {
    when (protocol) {
        ProviderType.OpenAI -> {
            DialectFieldLabel(stringResource(R.string.provider_dialect_max_tokens_field))
            SegmentedChoiceRow(
                options = listOf(MaxTokensField.MaxTokens, MaxTokensField.MaxCompletionTokens),
                selected = effective.maxTokensField,
                onSelect = { v -> onUpdate { it.copy(maxTokensField = v) } },
                label = { if (it == MaxTokensField.MaxTokens) "max_tokens" else "max_completion" },
            )
            DialectFieldLabel(stringResource(R.string.provider_dialect_system_role))
            SegmentedChoiceRow(
                options = listOf(SystemRoleMode.System, SystemRoleMode.Developer),
                selected = effective.systemRoleMode,
                onSelect = { v -> onUpdate { it.copy(systemRoleMode = v) } },
                label = { if (it == SystemRoleMode.System) "system" else "developer" },
            )
            PlainToggleRow(
                label = stringResource(R.string.provider_dialect_stream_options),
                checked = effective.sendStreamOptions,
                onCheckedChange = { v -> onUpdate { it.copy(sendStreamOptions = v) } },
            )
        }
        ProviderType.OpenAIResponses -> {
            DialectFieldLabel(stringResource(R.string.provider_dialect_cache_retention))
            SegmentedChoiceRow(
                options = listOf(
                    PromptCacheRetention.Default,
                    PromptCacheRetention.InMemory,
                    PromptCacheRetention.Extended24h,
                ),
                selected = effective.promptCacheRetention,
                onSelect = { v -> onUpdate { it.copy(promptCacheRetention = v) } },
                label = {
                    when (it) {
                        PromptCacheRetention.Default -> "默认"
                        PromptCacheRetention.InMemory -> "in_memory"
                        PromptCacheRetention.Extended24h -> "24h"
                        PromptCacheRetention.Disabled -> "关闭"
                    }
                },
            )
            DialectFieldLabel(stringResource(R.string.provider_dialect_server_state))
            SegmentedChoiceRow(
                options = listOf(ServerStateMode.Stateless, ServerStateMode.ChainedIfEligible),
                selected = effective.serverStateMode,
                onSelect = { v -> onUpdate { it.copy(serverStateMode = v) } },
                label = { if (it == ServerStateMode.Stateless) "无状态" else "链式续传" },
            )
            PlainToggleRow(
                label = stringResource(R.string.provider_dialect_encrypted_reasoning),
                checked = effective.includeEncryptedReasoning,
                onCheckedChange = { v -> onUpdate { it.copy(includeEncryptedReasoning = v) } },
            )
            PlainToggleRow(
                label = stringResource(R.string.provider_dialect_server_compaction),
                checked = effective.enableServerCompaction,
                onCheckedChange = { v -> onUpdate { it.copy(enableServerCompaction = v) } },
            )
        }
        ProviderType.Google, ProviderType.GeminiInteractions -> {
            DialectFieldLabel(stringResource(R.string.provider_dialect_thinking_summaries))
            SegmentedChoiceRow(
                options = listOf(ThinkingSummariesMode.Auto, ThinkingSummariesMode.None),
                selected = effective.thinkingSummaries,
                onSelect = { v -> onUpdate { it.copy(thinkingSummaries = v) } },
                label = { if (it == ThinkingSummariesMode.Auto) "auto" else "none" },
            )
            if (protocol == ProviderType.GeminiInteractions) {
                DialectFieldLabel(stringResource(R.string.provider_dialect_server_state))
                SegmentedChoiceRow(
                    options = listOf(ServerStateMode.Stateless, ServerStateMode.ChainedIfEligible),
                    selected = effective.serverStateMode,
                    onSelect = { v -> onUpdate { it.copy(serverStateMode = v) } },
                    label = { if (it == ServerStateMode.Stateless) "无状态" else "链式续传" },
                )
            } else {
                DialectFieldLabel(stringResource(R.string.provider_dialect_auth_style))
                SegmentedChoiceRow(
                    options = listOf(AuthStyle.GoogApiKey, AuthStyle.Bearer),
                    selected = effective.authStyle,
                    onSelect = { v -> onUpdate { it.copy(authStyle = v) } },
                    label = { if (it == AuthStyle.GoogApiKey) "x-goog-api-key" else "Bearer" },
                )
            }
            PlainToggleRow(
                label = stringResource(R.string.provider_dialect_url_context),
                checked = effective.enableUrlContext,
                onCheckedChange = { v -> onUpdate { it.copy(enableUrlContext = v) } },
            )
            PlainToggleRow(
                label = stringResource(R.string.provider_dialect_code_execution),
                checked = effective.enableCodeExecution,
                onCheckedChange = { v -> onUpdate { it.copy(enableCodeExecution = v) } },
            )
        }
        ProviderType.Claude -> {
            DialectFieldLabel(stringResource(R.string.provider_dialect_anthropic_version))
            SegmentedChoiceRow(
                options = listOf("2023-06-01", "2026-10-21"),
                selected = effective.anthropicVersion ?: "2023-06-01",
                onSelect = { v -> onUpdate { it.copy(anthropicVersion = v) } },
                label = { it },
            )
            DialectFieldLabel(stringResource(R.string.provider_dialect_prompt_cache_ttl))
            SegmentedChoiceRow(
                options = listOf(PromptCacheTtl.Ephemeral5m, PromptCacheTtl.Ephemeral1h, PromptCacheTtl.Disabled),
                selected = effective.promptCacheTtl,
                onSelect = { v -> onUpdate { it.copy(promptCacheTtl = v) } },
                label = {
                    when (it) {
                        PromptCacheTtl.Ephemeral5m -> "5m"
                        PromptCacheTtl.Ephemeral1h -> "1h"
                        PromptCacheTtl.Disabled -> "关闭"
                    }
                },
            )
            PlainToggleRow(
                label = stringResource(R.string.provider_dialect_strict_claude_2026_10),
                checked = effective.strictClaude202610,
                onCheckedChange = { v -> onUpdate { it.copy(strictClaude202610 = v) } },
            )
            PlainToggleRow(
                label = stringResource(R.string.provider_dialect_cache_block_fallback),
                checked = effective.promptCacheBlockFallback,
                onCheckedChange = { v -> onUpdate { it.copy(promptCacheBlockFallback = v) } },
            )
            PlainToggleRow(
                label = stringResource(R.string.provider_dialect_server_compaction),
                checked = effective.enableServerCompaction,
                onCheckedChange = { v -> onUpdate { it.copy(enableServerCompaction = v) } },
            )
        }
    }
}

@Composable
private fun DialectFieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.textColors.secondary,
    )
}
