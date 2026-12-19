import { useState } from "react";
import type {
  AuthStyle,
  ClaudeWebSearchVersion,
  MaxTokensField,
  PromptCacheRetention,
  PromptCacheTtl,
  ProtocolDialectPatch,
  ProviderType,
  ReasoningSummaryMode,
  ServerStateMode,
  SystemRoleMode,
  ThinkingSummariesMode,
} from "@/api/generated/mioModel.generated";
import {
  DIALECT_PRESET_SPECS,
  PROVIDER_PROTOCOL_META,
} from "@/api/generated/providerCatalog.generated";
import { AppIcons, Button, FieldLabel, Select, TactileSwitch } from "@/designsystem";

interface DialectProfileEditorProps {
  protocol: ProviderType;
  value: string;
  onChange: (nextJson: string) => void;
}

interface ParsedPatchState {
  patch: ProtocolDialectPatch;
  invalidJson: boolean;
}

export function parseDialectPatchJson(raw: string): ParsedPatchState {
  const trimmed = raw.trim();
  if (!trimmed) return { patch: {}, invalidJson: false };
  try {
    const parsed: unknown = JSON.parse(trimmed);
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
      return { patch: {}, invalidJson: true };
    }
    return { patch: parsed as ProtocolDialectPatch, invalidJson: false };
  } catch {
    return { patch: {}, invalidJson: true };
  }
}

export function serializeDialectPatch(patch: ProtocolDialectPatch): string {
  const cleaned: Record<string, unknown> = {};
  for (const [k, v] of Object.entries(patch)) {
    if (v !== undefined && v !== null && v !== "") {
      cleaned[k] = v;
    }
  }
  return Object.keys(cleaned).length === 0 ? "" : JSON.stringify(cleaned);
}

/**
 * 协议方言内联折叠配置面板（零 ModalDialog，严格写入 `ProtocolDialectPatch` 合法键集）。
 */
export function DialectProfileEditor({
  protocol,
  value,
  onChange,
}: DialectProfileEditorProps) {
  const [expanded, setExpanded] = useState(false);
  const { patch, invalidJson } = parseDialectPatchJson(value);

  const presets = DIALECT_PRESET_SPECS.filter((p) => p.protocol === protocol);
  const defaultPresetId = PROVIDER_PROTOCOL_META[protocol]?.defaultPresetId ?? "";
  const defaultPreset = presets.find((p) => p.id === defaultPresetId) ?? presets[0];
  const selectedPresetId = patch.presetId?.trim() || "";
  const activePreset = presets.find((p) => p.id === selectedPresetId) ?? defaultPreset;

  // 合并展示值：协议默认 Preset -> 当前选中 Preset -> 用户显式覆盖
  const eff: ProtocolDialectPatch = {
    ...(defaultPreset?.patch ?? {}),
    ...(activePreset?.patch ?? {}),
    ...patch,
  };

  const overrideCount = Object.keys(patch).filter((k) => k !== "presetId").length;
  const badgeText = invalidJson
    ? "JSON 无效"
    : selectedPresetId
      ? `${activePreset?.label ?? selectedPresetId}${overrideCount > 0 ? ` +${overrideCount}` : ""}`
      : overrideCount > 0
        ? `自定义 (${overrideCount})`
        : "协议默认";

  function applyField<K extends keyof ProtocolDialectPatch>(
    key: K,
    nextVal: ProtocolDialectPatch[K],
  ) {
    const next: ProtocolDialectPatch = { ...patch, [key]: nextVal };
    onChange(serializeDialectPatch(next));
  }

  function selectPreset(nextPresetId: string) {
    if (!nextPresetId || nextPresetId === defaultPresetId) {
      onChange("");
    } else {
      onChange(serializeDialectPatch({ presetId: nextPresetId }));
    }
  }

  return (
    <div className="rounded-[11px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)]">
      <button
        type="button"
        aria-expanded={expanded}
        onClick={() => setExpanded((v) => !v)}
        className="flex w-full cursor-pointer items-center justify-between gap-2 px-3.5 py-2.5 text-left"
      >
        <div className="flex min-w-0 items-center gap-2">
          <span className="text-[13px] font-medium text-[var(--mio-text)]">高级协议方言</span>
          <span
            className={`truncate rounded-full px-2 py-0.5 text-[11px] ${
              invalidJson
                ? "bg-[var(--mio-danger)]/15 text-[var(--mio-danger)]"
                : "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]"
            }`}
          >
            {badgeText}
          </span>
        </div>
        <AppIcons.ChevronDown
          className={`h-4 w-4 shrink-0 text-[var(--mio-text-muted)] transition-transform ${
            expanded ? "rotate-180" : ""
          }`}
        />
      </button>

      {expanded && (
        <div className="flex flex-col gap-3 border-t border-[var(--mio-hairline)] px-3.5 py-3">
          {invalidJson && (
            <div className="flex items-center justify-between gap-2 rounded-[8px] border border-[var(--mio-danger)]/40 bg-[var(--mio-danger)]/10 px-2.5 py-1.5 text-[11.5px] text-[var(--mio-danger)]">
              <span>已存方言配置 JSON 无效，请重新选择预设或恢复默认。</span>
              <Button variant="secondary" size="sm" onClick={() => onChange("")}>
                清空重置
              </Button>
            </div>
          )}

          <FieldLabel label="方言预设">
            <Select
              aria-label="方言预设"
              value={selectedPresetId || defaultPresetId}
              onChange={(e) => selectPreset(e.target.value)}
            >
              {presets.map((preset) => (
                <option key={preset.id} value={preset.id}>
                  {preset.label}
                </option>
              ))}
            </Select>
          </FieldLabel>
          {activePreset?.description && (
            <p className="-mt-1.5 text-[11.5px] text-[var(--mio-text-muted)]">
              {activePreset.description}
            </p>
          )}

          {protocol === "OpenAI" && (
            <div className="flex flex-col gap-2.5">
              <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
                <FieldLabel label="输出上限字段">
                  <Select
                    aria-label="输出上限字段"
                    value={eff.maxTokensField ?? "max_tokens"}
                    onChange={(e) => applyField("maxTokensField", e.target.value as MaxTokensField)}
                  >
                    <option value="max_tokens">max_tokens（经典兼容）</option>
                    <option value="max_completion_tokens">max_completion_tokens（现代）</option>
                  </Select>
                </FieldLabel>
                <FieldLabel label="系统提示角色">
                  <Select
                    aria-label="系统提示角色"
                    value={eff.systemRoleMode ?? "system"}
                    onChange={(e) => applyField("systemRoleMode", e.target.value as SystemRoleMode)}
                  >
                    <option value="system">system</option>
                    <option value="developer">developer</option>
                  </Select>
                </FieldLabel>
              </div>
              <ToggleRow
                label="流式请求附带 stream_options（用量统计）"
                checked={eff.sendStreamOptions ?? true}
                onChange={(v) => applyField("sendStreamOptions", v)}
              />
            </div>
          )}

          {protocol === "OpenAIResponses" && (
            <div className="flex flex-col gap-2.5">
              <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-3">
                <FieldLabel label="缓存保留策略">
                  <Select
                    aria-label="缓存保留策略"
                    value={eff.promptCacheRetention ?? "default"}
                    onChange={(e) =>
                      applyField("promptCacheRetention", e.target.value as PromptCacheRetention)
                    }
                  >
                    <option value="default">跟随服务端默认</option>
                    <option value="in_memory">in_memory</option>
                    <option value="24h">24h 扩展缓存</option>
                    <option value="disabled">不发送</option>
                  </Select>
                </FieldLabel>
                <FieldLabel label="服务端会话状态">
                  <Select
                    aria-label="服务端会话状态"
                    value={eff.serverStateMode ?? "stateless"}
                    onChange={(e) => applyField("serverStateMode", e.target.value as ServerStateMode)}
                  >
                    <option value="stateless">无状态（store: false）</option>
                    <option value="chained_if_eligible">链式续传（previous_response_id）</option>
                  </Select>
                </FieldLabel>
                <FieldLabel label="推理摘要">
                  <Select
                    aria-label="推理摘要"
                    value={eff.reasoningSummary ?? "omit"}
                    onChange={(e) =>
                      applyField("reasoningSummary", e.target.value as ReasoningSummaryMode)
                    }
                  >
                    <option value="omit">不请求</option>
                    <option value="auto">auto</option>
                    <option value="concise">concise</option>
                    <option value="detailed">detailed</option>
                  </Select>
                </FieldLabel>
              </div>
              <ToggleRow
                label="请求并回传加密推理状态（reasoning.encrypted_content）"
                checked={eff.includeEncryptedReasoning ?? true}
                onChange={(v) => applyField("includeEncryptedReasoning", v)}
              />
              <ToggleRow
                label="启用服务端内联自动压缩（context_management）"
                checked={eff.enableServerCompaction ?? false}
                onChange={(v) => applyField("enableServerCompaction", v)}
              />
            </div>
          )}

          {(protocol === "Google" || protocol === "GeminiInteractions") && (
            <div className="flex flex-col gap-2.5">
              <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
                <FieldLabel label="思考摘要模式">
                  <Select
                    aria-label="思考摘要模式"
                    value={eff.thinkingSummaries ?? "auto"}
                    onChange={(e) =>
                      applyField("thinkingSummaries", e.target.value as ThinkingSummariesMode)
                    }
                  >
                    <option value="auto">auto（自动返回）</option>
                    <option value="none">none（关闭摘要）</option>
                  </Select>
                </FieldLabel>
                {protocol === "GeminiInteractions" ? (
                  <FieldLabel label="服务端会话状态">
                    <Select
                      aria-label="服务端会话状态"
                      value={eff.serverStateMode ?? "stateless"}
                      onChange={(e) =>
                        applyField("serverStateMode", e.target.value as ServerStateMode)
                      }
                    >
                      <option value="stateless">无状态（store: false）</option>
                      <option value="chained_if_eligible">链式续传（previous_interaction_id）</option>
                    </Select>
                  </FieldLabel>
                ) : (
                  <FieldLabel label="鉴权方式">
                    <Select
                      aria-label="鉴权方式"
                      value={eff.authStyle ?? "goog_api_key"}
                      onChange={(e) => applyField("authStyle", e.target.value as AuthStyle)}
                    >
                      <option value="goog_api_key">x-goog-api-key（官方默认）</option>
                      <option value="bearer">Authorization: Bearer（兼容网关）</option>
                    </Select>
                  </FieldLabel>
                )}
              </div>
              <ToggleRow
                label="启用原生 URL Context 工具"
                checked={eff.enableUrlContext ?? false}
                onChange={(v) => applyField("enableUrlContext", v)}
              />
              <ToggleRow
                label="启用原生代码执行工具（code_execution）"
                checked={eff.enableCodeExecution ?? false}
                onChange={(v) => applyField("enableCodeExecution", v)}
              />
            </div>
          )}

          {protocol === "Claude" && (
            <div className="flex flex-col gap-2.5">
              <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-3">
                <FieldLabel label="Anthropic 版本">
                  <Select
                    aria-label="Anthropic 版本"
                    value={eff.anthropicVersion ?? "2023-06-01"}
                    onChange={(e) => applyField("anthropicVersion", e.target.value)}
                  >
                    <option value="2023-06-01">2023-06-01（经典）</option>
                    <option value="2026-10-21">2026-10-21（现代）</option>
                  </Select>
                </FieldLabel>
                <FieldLabel label="提示词缓存 TTL">
                  <Select
                    aria-label="提示词缓存 TTL"
                    value={eff.promptCacheTtl ?? "ephemeral5m"}
                    onChange={(e) => applyField("promptCacheTtl", e.target.value as PromptCacheTtl)}
                  >
                    <option value="ephemeral5m">5 分钟（5m）</option>
                    <option value="ephemeral1h">1 小时（1h）</option>
                    <option value="disabled">关闭缓存</option>
                  </Select>
                </FieldLabel>
                <FieldLabel label="原生搜索工具版本">
                  <Select
                    aria-label="原生搜索工具版本"
                    value={eff.claudeWebSearchVersion ?? "web_search20250305"}
                    onChange={(e) =>
                      applyField("claudeWebSearchVersion", e.target.value as ClaudeWebSearchVersion)
                    }
                  >
                    <option value="web_search20250305">20250305</option>
                    <option value="web_search20260209">20260209</option>
                    <option value="web_search20260318">20260318</option>
                  </Select>
                </FieldLabel>
              </div>
              <ToggleRow
                label="2026-10-21 严格模式（剥离温度/采样参数）"
                checked={eff.strictClaude202610 ?? false}
                onChange={(v) => applyField("strictClaude202610", v)}
              />
              <ToggleRow
                label="Bedrock / 转发代理块级缓存回退"
                checked={eff.promptCacheBlockFallback ?? false}
                onChange={(v) => applyField("promptCacheBlockFallback", v)}
              />
              <ToggleRow
                label="启用服务端自动压缩（compact beta）"
                checked={eff.enableServerCompaction ?? false}
                onChange={(v) => applyField("enableServerCompaction", v)}
              />
            </div>
          )}

          <div className="flex justify-end pt-1">
            <Button
              variant="secondary"
              size="sm"
              disabled={!value.trim()}
              onClick={() => onChange("")}
            >
              恢复协议默认
            </Button>
          </div>
        </div>
      )}
    </div>
  );
}

function ToggleRow({
  label,
  checked,
  onChange,
}: {
  label: string;
  checked: boolean;
  onChange: (v: boolean) => void;
}) {
  return (
    <div className="flex items-center justify-between gap-2 py-0.5">
      <span className="text-[12.5px] text-[var(--mio-text)]">{label}</span>
      <TactileSwitch checked={checked} onChange={onChange} label={label} />
    </div>
  );
}
