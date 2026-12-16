import { useEffect, useRef, useState } from "react";
import type { TtsPlaybackMode, VoiceProfile, VoiceProtocol } from "@/api/configTypes";
import type { GeminiVoice } from "@/api/runtimeTypes";
import {
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  EntityIcon,
  FieldLabel,
  ListRow,
  MasterDetailLayout,
  StatusBanner,
  TactileSwitch,
  Button,
  TextInput,
  Select,
} from "@/designsystem";
import { DisconnectedCard, validateOptionalHttpUrl } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";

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
  const scopeRev = useScopeRevision("voice");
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
  const prevSavedIdRef = useRef<string | null>(null);
  const draftRef = useRef(draft);
  draftRef.current = draft;
  const allVoicesRef = useRef(allVoices);
  allVoicesRef.current = allVoices;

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

  async function reload(preferId?: string | null, preserveDirty = false) {
    if (!client) return;
    const list = await client.listVoiceProfiles();
    const curDraft = draftRef.current;
    const prevSaved = curDraft
      ? allVoicesRef.current.find((v) => v.id === curDraft.id) ?? null
      : null;
    const isDirty = Boolean(
      curDraft && (!prevSaved || JSON.stringify(prevSaved) !== JSON.stringify(curDraft)),
    );
    setAllVoices(list);
    if (preserveDirty && isDirty) return;
    const scoped = list.filter((v) => v.kind === targetVoiceKind);
    const targetId = preferId === undefined ? curDraft?.id : preferId;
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
    if (!client || scopeRev === 0) return;
    reload(undefined, true).catch((e) => setError(String(e)));
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      if (draftRef.current && allVoicesRef.current.some((v) => v.id === draftRef.current?.id)) {
        prevSavedIdRef.current = draftRef.current.id;
      }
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

  function handleCancelDraft() {
    setError(null);
    setNotice(null);
    const prev =
      (prevSavedIdRef.current && scopedVoices.find((v) => v.id === prevSavedIdRef.current)) ||
      scopedVoices[0] ||
      null;
    openDraft(prev ? { ...prev } : null);
  }

  function handleSave() {
    if (!draft) return;
    const trimmedName = draft.name.trim();
    if (!trimmedName) {
      setError("请填写语音渠道名称");
      setNotice(null);
      return;
    }
    const urlErr = validateOptionalHttpUrl(draft.baseUrl, "Base URL");
    if (urlErr) {
      setError(urlErr);
      setNotice(null);
      return;
    }
    const cleaned: VoiceProfile = {
      ...draft,
      kind: targetVoiceKind,
      name: trimmedName,
      baseUrl: draft.baseUrl.trim(),
    };
    const exists = allVoices.some((v) => v.id === cleaned.id);
    const merged = exists
      ? allVoices.map((v) => (v.id === cleaned.id ? cleaned : v))
      : [...allVoices, cleaned];
    // 同通道互斥：启用新/改渠道时自动关闭同类型其余渠道
    const nextAll = cleaned.enabled
      ? merged.map((v) =>
          v.kind === targetVoiceKind && v.id !== cleaned.id ? { ...v, enabled: false } : v,
        )
      : merged;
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
      if (!created?.id) {
        throw new Error("音色复刻结果未确认，请先点击「获取云端音色」核对");
      }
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
      <StatusBanner
        error={error}
        notice={notice}
        onDismiss={() => {
          setError(null);
          setNotice(null);
        }}
      />

      <MasterDetailLayout
        listTitle={`${targetVoiceKind === "ASR" ? "ASR 渠道" : "TTS 渠道"}（${scopedVoices.length}）`}
        emptyIcon="Speak"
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
          !draft ? null : (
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
                      <Button
                        onClick={() => setDeleteTarget(draft)}
                        variant="danger"
                      >
                        删除
                      </Button>
                    )}
                  </div>
                }
              />

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <FieldLabel label="名称">
                  <TextInput
                    value={draft.name}
                    onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                  />
                </FieldLabel>
                <FieldLabel label="语音协议">
                  <Select
                    value={draft.protocol}
                    onChange={(e) =>
                      setDraft({ ...draft, protocol: e.target.value as VoiceProtocol })
                    }
                  >
                    {protocolOptions.map((p) => (
                      <option key={p.value} value={p.value}>
                        {p.label}
                      </option>
                    ))}
                  </Select>
                </FieldLabel>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1.5fr_1fr]">
                <FieldLabel label="Base URL（留空走协议默认）">
                  <TextInput
                    value={draft.baseUrl}
                    onChange={(e) => setDraft({ ...draft, baseUrl: e.target.value })}
                    mono
                  />
                </FieldLabel>
                <FieldLabel label="路径（可选）">
                  <TextInput
                    value={draft.path}
                    onChange={(e) => setDraft({ ...draft, path: e.target.value })}
                    mono
                  />
                </FieldLabel>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <FieldLabel label="模型标识">
                  <TextInput
                    value={draft.model}
                    onChange={(e) => setDraft({ ...draft, model: e.target.value })}
                    mono
                  />
                </FieldLabel>
                <FieldLabel label="API Key">
                  <TextInput
                    type="password"
                    value={draft.apiKey}
                    onChange={(e) => setDraft({ ...draft, apiKey: e.target.value })}
                    mono
                  />
                </FieldLabel>
              </div>

              {targetVoiceKind === "TTS" && (
                <>
                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                    <FieldLabel label="音色 ID">
                      <TextInput
                        value={draft.voice}
                        onChange={(e) => setDraft({ ...draft, voice: e.target.value })}
                        mono
                      />
                    </FieldLabel>
                    <FieldLabel label="音频格式">
                      <TextInput
                        value={draft.format}
                        onChange={(e) => setDraft({ ...draft, format: e.target.value })}
                        placeholder="mp3 / wav"
                        mono
                      />
                    </FieldLabel>
                    <FieldLabel label="播放模式">
                      <Select
                        value={draft.ttsPlaybackMode ?? "Batch"}
                        onChange={(e) =>
                          setDraft({ ...draft, ttsPlaybackMode: e.target.value as TtsPlaybackMode })
                        }
                      >
                        <option value="Batch">整段播放</option>
                        <option value="Streaming">流式播放</option>
                      </Select>
                    </FieldLabel>
                  </div>

                  <FieldLabel label="风格指令（可选）">
                    <TextInput
                      value={draft.instruction}
                      onChange={(e) => setDraft({ ...draft, instruction: e.target.value })}
                    />
                  </FieldLabel>

                  {draft.protocol === "Gemini" && (
                    <div className="flex flex-col gap-2.5 rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3">
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <span className="text-[12px] font-medium text-[var(--mio-text)]">
                          Gemini 音色与复刻
                        </span>
                        <div className="flex items-center gap-1.5">
                          <Button
                            disabled={loadingGemini}
                            onClick={() => void handleFetchGeminiVoices()}
                            variant="secondary"
                          >
                            {loadingGemini ? "拉取中…" : "拉取音色"}
                          </Button>
                          <Button
                            onClick={() => setRepOpen((v) => !v)}
                            variant="secondary"
                          >
                            {repOpen ? "收起复刻" : "复刻音色"}
                          </Button>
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
                            <TextInput
                              value={repName}
                              onChange={(e) => setRepName(e.target.value)}
                              placeholder="自定义音色名"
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
                            <Button
                              disabled={
                                replicating || !repName.trim() || !repSampleB64 || !repConsentB64
                              }
                              onClick={() => void handleReplicateGeminiVoice()}
                              variant="primary"
                            >
                              {replicating ? "复刻中…" : "提交复刻"}
                            </Button>
                          </div>
                        </div>
                      )}
                    </div>
                  )}
                </>
              )}

              <div className="flex justify-end gap-2 border-t border-[var(--mio-border)]/60 pt-3">
                {!isSaved && (
                  <Button disabled={busy} onClick={handleCancelDraft} variant="secondary">
                    取消
                  </Button>
                )}
                <Button disabled={busy || !draft.name.trim()} onClick={handleSave} variant="primary">
                  保存语音渠道
                </Button>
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
