import { useEffect, useRef, useState } from "react";
import type { TtsPlaybackMode, VoiceProfile, VoiceProtocol } from "@/api/configTypes";
import type { GeminiVoice } from "@/api/runtimeTypes";
import {
  CardGroup,
  ConfirmDialog,
  DANGER_BTN_CLS,
  DetailPanelHeader,
  EmptyState,
  EntityIcon,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  ListRow,
  MasterDetailLayout,
  PRIMARY_BTN_CLS,
  StatusBanner,
  TactileSwitch,
} from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";
import { useNodeStore } from "@/store/nodeStore";

const ASR_PROTOCOLS: { value: VoiceProtocol; label: string }[] = [
  { value: "OpenAICompat", label: "OpenAI 兼容" },
  { value: "MiMo", label: "小米 MiMo" },
  { value: "DeepSeek", label: "DeepSeek" },
  { value: "Qwen", label: "阿里云" },
  { value: "StepFun", label: "StepFun" },
  { value: "Doubao", label: "豆包语音" },
];

const TTS_PROTOCOLS: { value: VoiceProtocol; label: string }[] = [
  { value: "OpenAICompat", label: "OpenAI 兼容" },
  { value: "MiMo", label: "小米 MiMo" },
  { value: "Gemini", label: "Gemini TTS" },
  { value: "DeepSeek", label: "DeepSeek" },
  { value: "MiniMax", label: "MiniMax" },
  { value: "Qwen", label: "阿里云" },
  { value: "Grok", label: "Grok" },
  { value: "ElevenLabs", label: "ElevenLabs" },
  { value: "StepFun", label: "StepFun" },
  { value: "FishAudio", label: "Fish Audio" },
  { value: "Doubao", label: "豆包语音" },
];

interface VoiceProvidersSectionProps {
  kind: "asr" | "tts";
  createSignal: number;
}

/** 提供商分栏 3 & 4：语音识别 (ASR) / 语音合成 (TTS)（主从双栏原位编辑，彻底取消弹窗）。 */
export function VoiceProvidersSection({ kind, createSignal }: VoiceProvidersSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [allVoices, setAllVoices] = useState<VoiceProfile[]>([]);
  const [draft, setDraft] = useState<VoiceProfile | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<VoiceProfile | null>(null);
  const [busy, setBusy] = useState(false);
  const [geminiVoices, setGeminiVoices] = useState<GeminiVoice[]>([]);
  const [loadingGemini, setLoadingGemini] = useState(false);
  const [repOpen, setRepOpen] = useState(false);
  const [repName, setRepName] = useState("");
  const [repSampleB64, setRepSampleB64] = useState("");
  const [repSampleName, setRepSampleName] = useState("");
  const [repConsentB64, setRepConsentB64] = useState("");
  const [repConsentName, setRepConsentName] = useState("");
  const [replicating, setReplicating] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  const targetVoiceKind = kind === "asr" ? "ASR" : "TTS";
  const protocolOptions = kind === "asr" ? ASR_PROTOCOLS : TTS_PROTOCOLS;

  function openDraft(next: VoiceProfile | null) {
    setGeminiVoices([]);
    setRepOpen(false);
    setRepName("");
    setRepSampleB64("");
    setRepSampleName("");
    setRepConsentB64("");
    setRepConsentName("");
    setDraft(next);
  }

  function pickAudioBase64(
    file: File | undefined,
    setB64: (v: string) => void,
    setFileName: (v: string) => void,
  ) {
    if (!file) return;
    setFileName(file.name);
    const reader = new FileReader();
    reader.onload = () => {
      const s = typeof reader.result === "string" ? reader.result : "";
      setB64(s.includes(",") ? s.slice(s.indexOf(",") + 1) : s);
    };
    reader.readAsDataURL(file);
  }

  async function reload(preferId?: string | null) {
    if (!client) return;
    const list = await client.listVoiceProfiles();
    setAllVoices(list);
    const scoped = list.filter((v) => v.kind === targetVoiceKind);
    const targetId = preferId === undefined ? draft?.id : preferId;
    const matched = scoped.find((v) => v.id === targetId) ?? scoped[0] ?? null;
    openDraft(matched ? { ...matched } : null);
  }

  useEffect(() => {
    setError(null);
    setNotice(null);
    if (!client) return;
    reload(null).catch((e) => setError(String(e)));
  }, [client, kind]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setError(null);
      setNotice(null);
      openDraft({
        id: `voice-${Date.now()}`,
        name: "",
        kind: targetVoiceKind,
        protocol: "OpenAICompat",
        baseUrl: "",
        apiKey: "",
        path: "",
        model: "",
        voice: "",
        instruction: "",
        format: "mp3",
        maxCharsPerSegment: 3000,
        enabled: false,
        ttsPlaybackMode: "Batch",
        voiceDisplayName: "",
      });
    }
    lastSignalRef.current = createSignal;
  }, [createSignal, targetVoiceKind]);

  if (!client) return <DisconnectedCard />;

  const scopedVoices = allVoices.filter((v) => v.kind === targetVoiceKind);
  const isSaved = Boolean(draft && scopedVoices.some((v) => v.id === draft.id));

  async function persistVoices(nextAll: VoiceProfile[], preferId?: string | null, msg?: string) {
    if (!client) return;
    setBusy(true);
    setError(null);
    try {
      await client.saveVoiceProfiles(nextAll);
      await reload(preferId);
      if (msg) setNotice(msg);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  function handleSave() {
    if (!draft) return;
    const cleaned: VoiceProfile = {
      ...draft,
      kind: targetVoiceKind,
      name: draft.name.trim() || draft.model.trim() || draft.protocol,
    };
    const exists = allVoices.some((v) => v.id === cleaned.id);
    const nextAll = exists
      ? allVoices.map((v) => (v.id === cleaned.id ? cleaned : v))
      : [...allVoices, cleaned];
    void persistVoices(
      nextAll,
      cleaned.id,
      `${targetVoiceKind === "ASR" ? "语音识别" : "语音合成"}渠道已保存`,
    );
  }

  function handleToggleEnabled(enabled: boolean) {
    if (!draft) return;
    setDraft({ ...draft, enabled });
    if (!isSaved) return;
    const nextAll = allVoices.map((v) => {
      if (v.kind !== targetVoiceKind) return v;
      if (v.id === draft.id) return { ...v, enabled };
      return enabled ? { ...v, enabled: false } : v;
    });
    void persistVoices(nextAll, draft.id);
  }

  async function handleFetchGeminiVoices() {
    if (!client || !draft) return;
    setLoadingGemini(true);
    setError(null);
    try {
      const list = await client.listGeminiVoices(draft);
      setGeminiVoices(list);
      setNotice(`已获取 ${list.length} 个 Gemini 音色`);
    } catch (e) {
      setError(`拉取 Gemini 音色失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setLoadingGemini(false);
    }
  }

  async function handleReplicateGeminiVoice() {
    if (!client || !draft || !repName.trim() || !repSampleB64 || !repConsentB64) return;
    setReplicating(true);
    setError(null);
    try {
      const created = await client.replicateGeminiVoice(
        draft,
        repName.trim(),
        repSampleB64,
        repConsentB64,
      );
      setGeminiVoices((prev) => [created, ...prev.filter((v) => v.id !== created.id)]);
      setDraft({ ...draft, voice: created.id, voiceDisplayName: created.displayName });
      setRepOpen(false);
      setRepName("");
      setRepSampleB64("");
      setRepSampleName("");
      setRepConsentB64("");
      setRepConsentName("");
      setNotice(`音色复刻成功：${created.displayName || created.id}`);
    } catch (e) {
      setError(`音色复刻失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setReplicating(false);
    }
  }

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner error={error} notice={notice} />

      <MasterDetailLayout
        listTitle={`${targetVoiceKind === "ASR" ? "ASR 渠道" : "TTS 渠道"}（${scopedVoices.length}）`}
        listEmpty={scopedVoices.length === 0}
        listContent={scopedVoices.map((v) => (
          <ListRow
            key={v.id}
            appearance="grouped"
            active={draft?.id === v.id}
            onClick={() => openDraft({ ...v })}
            leading={<EntityIcon name={v.name || v.protocol} brandType="provider" size={32} />}
            title={v.name || v.model || "未命名"}
            badge={
              v.enabled ? (
                <span className="rounded-full bg-[var(--mio-accent-soft)]/70 px-1.5 py-0.5 text-[10px] font-medium text-[var(--mio-accent-soft-fg)]">
                  启用
                </span>
              ) : undefined
            }
            subtitle={<span className="font-mono">{v.protocol}</span>}
          />
        ))}
        detailContent={
          !draft ? (
            <CardGroup title={targetVoiceKind === "ASR" ? "语音识别配置" : "语音合成配置"}>
              <EmptyState className="py-10" />
            </CardGroup>
          ) : (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                leading={
                  <EntityIcon
                    name={draft.name || draft.protocol}
                    brandType="provider"
                    size={38}
                  />
                }
                title={draft.name.trim() || `新建${targetVoiceKind}渠道`}
                subtitle={<span className="font-mono">{draft.protocol}</span>}
                actions={
                  <div className="flex items-center gap-2.5">
                    <span className="text-[12px] text-[var(--mio-text-muted)]">启用</span>
                    <TactileSwitch
                      checked={draft.enabled}
                      onChange={handleToggleEnabled}
                      label="启用此语音渠道"
                    />
                    {isSaved && (
                      <button
                        type="button"
                        onClick={() => setDeleteTarget(draft)}
                        className={DANGER_BTN_CLS}
                      >
                        删除
                      </button>
                    )}
                  </div>
                }
              />

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <FieldLabel label="名称">
                  <input
                    value={draft.name}
                    onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                    className={FIELD_CLS}
                  />
                </FieldLabel>
                <FieldLabel label="语音协议">
                  <select
                    value={draft.protocol}
                    onChange={(e) =>
                      setDraft({ ...draft, protocol: e.target.value as VoiceProtocol })
                    }
                    className={FIELD_CLS}
                  >
                    {protocolOptions.map((p) => (
                      <option key={p.value} value={p.value}>
                        {p.label}
                      </option>
                    ))}
                  </select>
                </FieldLabel>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1.5fr_1fr]">
                <FieldLabel label="Base URL（留空走协议默认）">
                  <input
                    value={draft.baseUrl}
                    onChange={(e) => setDraft({ ...draft, baseUrl: e.target.value })}
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
                <FieldLabel label="路径（可选）">
                  <input
                    value={draft.path}
                    onChange={(e) => setDraft({ ...draft, path: e.target.value })}
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <FieldLabel label="模型标识">
                  <input
                    value={draft.model}
                    onChange={(e) => setDraft({ ...draft, model: e.target.value })}
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
                <FieldLabel label="API Key">
                  <input
                    type="password"
                    value={draft.apiKey}
                    onChange={(e) => setDraft({ ...draft, apiKey: e.target.value })}
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
              </div>

              {targetVoiceKind === "TTS" && (
                <>
                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                    <FieldLabel label="音色 ID">
                      <input
                        value={draft.voice}
                        onChange={(e) => setDraft({ ...draft, voice: e.target.value })}
                        className={`${FIELD_CLS} font-mono`}
                      />
                    </FieldLabel>
                    <FieldLabel label="音频格式">
                      <input
                        value={draft.format}
                        onChange={(e) => setDraft({ ...draft, format: e.target.value })}
                        placeholder="mp3 / wav"
                        className={`${FIELD_CLS} font-mono`}
                      />
                    </FieldLabel>
                    <FieldLabel label="播放模式">
                      <select
                        value={draft.ttsPlaybackMode ?? "Batch"}
                        onChange={(e) =>
                          setDraft({ ...draft, ttsPlaybackMode: e.target.value as TtsPlaybackMode })
                        }
                        className={FIELD_CLS}
                      >
                        <option value="Batch">整段播放</option>
                        <option value="Streaming">流式播放</option>
                      </select>
                    </FieldLabel>
                  </div>

                  <FieldLabel label="风格指令（可选）">
                    <input
                      value={draft.instruction}
                      onChange={(e) => setDraft({ ...draft, instruction: e.target.value })}
                      className={FIELD_CLS}
                    />
                  </FieldLabel>

                  {draft.protocol === "Gemini" && (
                    <div className="flex flex-col gap-2.5 rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3">
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <span className="text-[12px] font-medium text-[var(--mio-text)]">
                          Gemini 音色与复刻
                        </span>
                        <div className="flex items-center gap-1.5">
                          <button
                            type="button"
                            disabled={loadingGemini}
                            onClick={() => void handleFetchGeminiVoices()}
                            className={GHOST_BTN_CLS}
                          >
                            {loadingGemini ? "拉取中…" : "拉取音色"}
                          </button>
                          <button
                            type="button"
                            onClick={() => setRepOpen((v) => !v)}
                            className={GHOST_BTN_CLS}
                          >
                            {repOpen ? "收起复刻" : "复刻音色"}
                          </button>
                        </div>
                      </div>
                      {geminiVoices.length > 0 && (
                        <div className="flex max-h-[112px] flex-wrap gap-1.5 overflow-y-auto">
                          {geminiVoices.map((gv) => {
                            const active = draft.voice === gv.id;
                            return (
                              <button
                                key={gv.id}
                                type="button"
                                onClick={() =>
                                  setDraft({
                                    ...draft,
                                    voice: gv.id,
                                    voiceDisplayName: gv.displayName,
                                  })
                                }
                                className={`mio-pressable cursor-pointer rounded-full border px-2.5 py-1 text-[11.5px] ${
                                  active
                                    ? "border-[var(--mio-accent)]/60 bg-[var(--mio-accent-soft)] text-[var(--mio-accent-soft-fg)]"
                                    : "border-[var(--mio-border)]/80 bg-[var(--mio-surface)] text-[var(--mio-text-muted)]"
                                }`}
                              >
                                {gv.displayName || gv.id}
                              </button>
                            );
                          })}
                        </div>
                      )}
                      {repOpen && (
                        <div className="flex flex-col gap-2 border-t border-[var(--mio-border)]/60 pt-2.5">
                          <FieldLabel label="复刻音色名称">
                            <input
                              value={repName}
                              onChange={(e) => setRepName(e.target.value)}
                              placeholder="自定义音色名"
                              className={FIELD_CLS}
                            />
                          </FieldLabel>
                          <div className="grid grid-cols-2 gap-2">
                            <label className="mio-pressable flex cursor-pointer items-center justify-between rounded-[10px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface)] px-2.5 py-1.5 text-[11.5px] text-[var(--mio-text-muted)]">
                              <span className="truncate">{repSampleName || "选择样本音频"}</span>
                              <input
                                type="file"
                                accept="audio/*"
                                className="hidden"
                                onChange={(e) =>
                                  pickAudioBase64(
                                    e.target.files?.[0],
                                    setRepSampleB64,
                                    setRepSampleName,
                                  )
                                }
                              />
                            </label>
                            <label className="mio-pressable flex cursor-pointer items-center justify-between rounded-[10px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface)] px-2.5 py-1.5 text-[11.5px] text-[var(--mio-text-muted)]">
                              <span className="truncate">{repConsentName || "选择授权录音"}</span>
                              <input
                                type="file"
                                accept="audio/*"
                                className="hidden"
                                onChange={(e) =>
                                  pickAudioBase64(
                                    e.target.files?.[0],
                                    setRepConsentB64,
                                    setRepConsentName,
                                  )
                                }
                              />
                            </label>
                          </div>
                          <div className="flex justify-end">
                            <button
                              type="button"
                              disabled={
                                replicating || !repName.trim() || !repSampleB64 || !repConsentB64
                              }
                              onClick={() => void handleReplicateGeminiVoice()}
                              className={PRIMARY_BTN_CLS}
                            >
                              {replicating ? "复刻中…" : "提交复刻"}
                            </button>
                          </div>
                        </div>
                      )}
                    </div>
                  )}
                </>
              )}

              <div className="flex justify-end gap-2 border-t border-[var(--mio-border)]/60 pt-3">
                <button
                  type="button"
                  disabled={busy}
                  onClick={handleSave}
                  className={PRIMARY_BTN_CLS}
                >
                  保存语音渠道
                </button>
              </div>
            </CardGroup>
          )
        }
      />

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除语音渠道？"
        description={
          deleteTarget
            ? `确定删除语音渠道「${deleteTarget.name || deleteTarget.model || deleteTarget.id}」？`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={() => {
          if (!deleteTarget) return;
          const nextAll = allVoices.filter((v) => v.id !== deleteTarget.id);
          setDeleteTarget(null);
          void persistVoices(nextAll, null, "语音渠道已删除");
        }}
      />
    </div>
  );
}
