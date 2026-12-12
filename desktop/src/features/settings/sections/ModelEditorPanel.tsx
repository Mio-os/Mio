import { useState } from "react";
import type { Modality, ModelInfo, ModelType, Provider } from "@/api/types";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { SegmentedPill, type SegmentedOption } from "@/designsystem/components/SegmentedPill";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { ModelBrandIcon } from "@/designsystem/icons/ModelBrandIcon";
import { ModelThinkingEditor } from "./ModelThinkingEditor";
import {
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
} from "./SocketGuard";
import {
  availableVideoInputFormat,
  DEFAULT_CONTEXT_TOKENS,
  GENERAL_MODEL_TYPES,
  getNativeWebSearchEnabled,
  getVideoInputMode,
  INPUT_MODALITY_OPTIONS,
  isAutoVideoSupported,
  MODEL_TYPE_LABELS,
  resolveNativeWebSearchLabel,
  SAMPLING_TEMPERATURE_MAX,
  SAMPLING_TEMPERATURE_MIN,
  SAMPLING_TOP_P_MAX,
  SAMPLING_TOP_P_MIN,
  type VideoInputMode,
  withNativeWebSearchEnabled,
  withVideoInputMode,
} from "./providerModelHelpers";

type EditorTab = "basic" | "thinking";

const EDITOR_TABS: readonly SegmentedOption<EditorTab>[] = [
  { value: "basic", label: "基础与参数" },
  { value: "thinking", label: "思考映射" },
];

const GENERAL_TYPE_OPTS: readonly SegmentedOption<ModelType>[] = GENERAL_MODEL_TYPES.map((t) => ({
  value: t,
  label: MODEL_TYPE_LABELS[t],
}));

interface ModelEditorPanelProps {
  provider: Provider;
  model: ModelInfo;
  isNew?: boolean;
  busy?: boolean;
  onBack: () => void;
  onSave: (next: ModelInfo) => Promise<void>;
}

/**
 * 完整模型编辑面板（1:1 对齐安卓 `ModelEditSections.kt` + `ModelThinkingContent.kt`）：
 * 支持基础信息、4 类通用模型类型、上下文/温度/Top P/最大输出、输入模态、视频输入、原生联网搜索与思考映射编辑。
 */
export function ModelEditorPanel({
  provider,
  model,
  isNew = false,
  busy = false,
  onBack,
  onSave,
}: ModelEditorPanelProps) {
  const [draft, setDraft] = useState<ModelInfo>(() => ({
    ...model,
    inputModalities:
      model.inputModalities && model.inputModalities.length > 0
        ? [...model.inputModalities]
        : ["TEXT"],
  }));
  const [tab, setTab] = useState<EditorTab>("basic");
  const [tempText, setTempText] = useState(
    model.temperature !== null && model.temperature !== undefined ? String(model.temperature) : "",
  );
  const [topPText, setTopPText] = useState(
    model.topP !== null && model.topP !== undefined ? String(model.topP) : "",
  );
  const [copiedId, setCopiedId] = useState(false);

  const parsedTemp = parseOptionalNumber(tempText);
  const parsedTopP = parseOptionalNumber(topPText);
  const tempError =
    parsedTemp.invalid ||
    (parsedTemp.value !== null &&
      (parsedTemp.value < SAMPLING_TEMPERATURE_MIN || parsedTemp.value > SAMPLING_TEMPERATURE_MAX))
      ? `需在 ${SAMPLING_TEMPERATURE_MIN} ~ ${SAMPLING_TEMPERATURE_MAX} 之间`
      : null;
  const topPError =
    parsedTopP.invalid ||
    (parsedTopP.value !== null &&
      (parsedTopP.value < SAMPLING_TOP_P_MIN || parsedTopP.value > SAMPLING_TOP_P_MAX))
      ? `需在 ${SAMPLING_TOP_P_MIN} ~ ${SAMPLING_TOP_P_MAX} 之间`
      : null;

  const isChat = draft.type === "CHAT";
  const currentModalities: Modality[] =
    draft.inputModalities && draft.inputModalities.length > 0 ? draft.inputModalities : ["TEXT"];
  const videoFormat = availableVideoInputFormat(provider);
  const videoMode = getVideoInputMode(draft, provider);
  const nativeSearchLabel = resolveNativeWebSearchLabel(provider, draft.wireId);

  const videoOptions: readonly SegmentedOption<VideoInputMode>[] = [
    { value: "Auto", label: "自动" },
    { value: "Disabled", label: "关闭" },
    {
      value: "Enabled",
      label: videoFormat === "GeminiInline" ? "开启（内联）" : "开启（视频 URL）",
    },
  ];

  function toggleModality(mod: Modality) {
    const has = currentModalities.includes(mod);
    const next = has
      ? currentModalities.filter((m) => m !== mod)
      : [...currentModalities, mod];
    setDraft((d) => ({ ...d, inputModalities: next.length > 0 ? next : ["TEXT"] }));
  }

  async function handleCopyId() {
    if (!draft.wireId) return;
    await navigator.clipboard?.writeText(draft.wireId).catch(() => undefined);
    setCopiedId(true);
    setTimeout(() => setCopiedId(false), 1200);
  }

  async function handleSubmit() {
    if (tempError || topPError || !draft.wireId.trim()) return;
    await onSave({
      ...draft,
      wireId: draft.wireId.trim(),
      name: draft.name.trim() || draft.wireId.trim(),
      temperature: isChat ? parsedTemp.value : null,
      topP: isChat ? parsedTopP.value : null,
      maxOutputTokens: isChat ? (draft.maxOutputTokens ?? null) : null,
      inputModalities: currentModalities,
    });
  }

  return (
    <div className="flex flex-col gap-3.5">
      {/* 顶部返回与子页签 */}
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex min-w-0 items-center gap-2">
          <IconButton label="返回模型列表" size="sm" onClick={onBack}>
            <AppIcons.ChevronLeft className="h-4 w-4" />
          </IconButton>
          <ModelBrandIcon wireId={draft.wireId} name={draft.name} className="h-4 w-4 shrink-0" />
          <span className="truncate text-[13.5px] font-semibold text-[var(--mio-text)]">
            {draft.name || draft.wireId || "编辑模型"}
          </span>
        </div>
        <SegmentedPill value={tab} options={EDITOR_TABS} onChange={setTab} size="sm" />
      </div>

      {tab === "basic" ? (
        <div className="flex flex-col gap-3.5">
          <EntityCard className="flex flex-col gap-3">
            <div className="text-[12.5px] font-semibold text-[var(--mio-accent)]">基础信息</div>

            <FieldLabel label="模型 ID">
              <div className="flex items-center gap-1.5">
                <input
                  value={draft.wireId}
                  readOnly={!isNew}
                  onChange={(e) => setDraft({ ...draft, wireId: e.target.value })}
                  className={`${FIELD_CLS} flex-1 font-mono ${!isNew ? "opacity-75" : ""}`}
                />
                {!isNew && draft.wireId && (
                  <IconButton label="复制模型 ID" size="sm" onClick={() => void handleCopyId()}>
                    {copiedId ? (
                      <AppIcons.Copied className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
                    ) : (
                      <AppIcons.Copy className="h-3.5 w-3.5" />
                    )}
                  </IconButton>
                )}
              </div>
            </FieldLabel>

            <FieldLabel label="显示名称">
              <input
                value={draft.name}
                onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                className={FIELD_CLS}
              />
            </FieldLabel>

            <div className="flex flex-col gap-1.5">
              <span className="text-[12px] text-[var(--mio-text-muted)]">模型类型</span>
              <SegmentedPill
                value={(GENERAL_MODEL_TYPES.includes(draft.type as ModelType) ? draft.type : "CHAT") as ModelType}
                options={GENERAL_TYPE_OPTS}
                onChange={(type) => setDraft({ ...draft, type })}
                size="sm"
              />
            </div>
          </EntityCard>

          {isChat && (
            <EntityCard className="flex flex-col gap-3.5">
              <div className="text-[12.5px] font-semibold text-[var(--mio-accent)]">聊天参数</div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <FieldLabel label="上下文窗口（tokens）">
                  <input
                    type="number"
                    min={0}
                    step={1024}
                    value={draft.contextTokens && draft.contextTokens > 0 ? draft.contextTokens : ""}
                    placeholder={`默认 ${DEFAULT_CONTEXT_TOKENS}`}
                    onChange={(e) => {
                      const v = e.target.value.replace(/\D/g, "");
                      setDraft({ ...draft, contextTokens: v ? Number(v) : 0 });
                    }}
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>

                <FieldLabel label="最大输出（max_tokens）">
                  <input
                    type="number"
                    min={1}
                    step={256}
                    value={draft.maxOutputTokens ?? ""}
                    placeholder="留空跟随模型默认"
                    onChange={(e) => {
                      const raw = e.target.value.trim();
                      if (!raw) setDraft({ ...draft, maxOutputTokens: null });
                      else {
                        const n = Number.parseInt(raw, 10);
                        if (Number.isFinite(n) && n > 0) setDraft({ ...draft, maxOutputTokens: n });
                      }
                    }}
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>

                <FieldLabel label="温度（Temperature · 0 ~ 2）">
                  <input
                    value={tempText}
                    placeholder="留空不发送"
                    onChange={(e) => setTempText(e.target.value)}
                    className={`${FIELD_CLS} font-mono ${tempError ? "border-[var(--mio-danger)]" : ""}`}
                  />
                  {tempError && (
                    <span className="text-[11px] text-[var(--mio-danger)]">{tempError}</span>
                  )}
                </FieldLabel>

                <FieldLabel label="Top P（0 ~ 1）">
                  <input
                    value={topPText}
                    placeholder="留空不发送"
                    onChange={(e) => setTopPText(e.target.value)}
                    className={`${FIELD_CLS} font-mono ${topPError ? "border-[var(--mio-danger)]" : ""}`}
                  />
                  {topPError && (
                    <span className="text-[11px] text-[var(--mio-danger)]">{topPError}</span>
                  )}
                </FieldLabel>
              </div>

              <div className="flex flex-col gap-1.5">
                <span className="text-[12px] text-[var(--mio-text-muted)]">输入模态</span>
                <div className="flex flex-wrap gap-2">
                  {INPUT_MODALITY_OPTIONS.map((opt) => {
                    const active = currentModalities.includes(opt.value);
                    return (
                      <button
                        key={opt.value}
                        type="button"
                        onClick={() => toggleModality(opt.value)}
                        className={`mio-tactile inline-flex cursor-pointer items-center gap-1.5 rounded-full border px-3 py-1 text-[12px] ${
                          active
                            ? "border-[var(--mio-accent)]/60 bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                            : "border-[var(--mio-border)] bg-[var(--mio-surface-container)]/40 text-[var(--mio-text-muted)]"
                        }`}
                      >
                        {active && <AppIcons.Copied className="h-3.5 w-3.5 text-[var(--mio-accent)]" />}
                        <span>{opt.label}</span>
                      </button>
                    );
                  })}
                </div>
              </div>

              {videoFormat && (
                <div className="flex flex-col gap-1.5">
                  <span className="text-[12px] text-[var(--mio-text-muted)]">视频输入</span>
                  <SegmentedPill
                    value={videoMode}
                    options={videoOptions}
                    onChange={(mode) => setDraft((d) => withVideoInputMode(d, provider, mode))}
                    size="sm"
                  />
                  {videoMode === "Auto" && (
                    <span className="text-[11px] text-[var(--mio-text-muted)]">
                      {isAutoVideoSupported(provider, draft)
                        ? "当前模型与官方渠道已自动识别支持视频输入"
                        : "未在自动白名单中；如渠道支持可手动切换为「开启」"}
                    </span>
                  )}
                </div>
              )}

              {nativeSearchLabel && (
                <div className="flex items-center justify-between pt-0.5">
                  <span className="text-[12.5px] text-[var(--mio-text)]">
                    启用 {nativeSearchLabel} 原生联网搜索
                  </span>
                  <TactileSwitch
                    checked={getNativeWebSearchEnabled(draft)}
                    onChange={(enabled) => setDraft((d) => withNativeWebSearchEnabled(d, enabled))}
                    label="原生联网搜索"
                  />
                </div>
              )}
            </EntityCard>
          )}
        </div>
      ) : (
        <ModelThinkingEditor
          providerType={provider.type}
          isChatModel={isChat}
          thinking={draft.thinking}
          onChange={(nextThinking) => setDraft((d) => ({ ...d, thinking: nextThinking }))}
        />
      )}

      <div className="flex justify-end gap-2 pt-1">
        <button type="button" onClick={onBack} className={GHOST_BTN_CLS}>
          取消
        </button>
        <button
          type="button"
          disabled={busy || Boolean(tempError) || Boolean(topPError) || !draft.wireId.trim()}
          onClick={() => void handleSubmit()}
          className={PRIMARY_BTN_CLS}
        >
          <AppIcons.Save className="h-3.5 w-3.5" />
          <span>{busy ? "保存中…" : "保存模型"}</span>
        </button>
      </div>
    </div>
  );
}

function parseOptionalNumber(raw: string): { value: number | null; invalid: boolean } {
  const trimmed = raw.trim();
  if (!trimmed) return { value: null, invalid: false };
  const n = Number(trimmed);
  if (!Number.isFinite(n)) return { value: null, invalid: true };
  return { value: n, invalid: false };
}
