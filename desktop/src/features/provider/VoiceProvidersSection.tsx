import { useEffect, useRef, useState } from "react";
import type { TtsPlaybackMode, VoiceProfile, VoiceProtocol } from "@/api/configTypes";
import {
  Button,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  EntityIcon,
  FieldLabel,
  ListRow,
  MasterDetailLayout,
  Select,
  StatusBanner,
  TactileSwitch,
  TextInput,
} from "@/designsystem";
import { DisconnectedCard, validateOptionalHttpUrl } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { VoiceGeminiPanel } from "./VoiceGeminiPanel";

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
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const prevSavedIdRef = useRef<string | null>(null);
  const draftRef = useRef(draft);
  draftRef.current = draft;
  const allVoicesRef = useRef(allVoices);
  allVoicesRef.current = allVoices;
  const clientRef = useRef(client);
  clientRef.current = client;
  const loadSeqRef = useRef(0);

  const targetVoiceKind = kind === "asr" ? "ASR" : "TTS";
  const protocolOptions = kind === "asr" ? ASR_PROTOCOLS : TTS_PROTOCOLS;

  async function reload(preferId?: string | null, preserveDirty = false) {
    if (!client) return;
    const reqClient = client;
    const seq = ++loadSeqRef.current;
    const list = await reqClient.listVoiceProfiles();
    if (seq !== loadSeqRef.current || clientRef.current !== reqClient) return;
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
    setDraft(matched ? { ...matched } : null);
  }

  useEffect(() => {
    loadSeqRef.current += 1;
    prevSavedIdRef.current = null;
    setAllVoices([]);
    setDraft(null);
    setDeleteTarget(null);
    setBusy(false);
    setError(null);
    setNotice(null);
    if (!client) return;
    const reqClient = client;
    reload(null).catch((e) => {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    });
  }, [client, kind]);

  useEffect(() => {
    if (!client || scopeRev === 0) return;
    const reqClient = client;
    reload(undefined, true).catch((e) => {
      if (clientRef.current === reqClient) setError(e instanceof Error ? e.message : String(e));
    });
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      if (draftRef.current && allVoicesRef.current.some((v) => v.id === draftRef.current?.id)) {
        prevSavedIdRef.current = draftRef.current.id;
      }
      setError(null);
      setNotice(null);
      setDraft({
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

  async function persistVoices(
    nextAll: VoiceProfile[],
    preferId?: string | null,
    msg?: string,
    options?: { preserveDirty?: boolean },
  ): Promise<boolean> {
    if (!client) return false;
    const reqClient = client;
    setBusy(true);
    setError(null);
    try {
      await reqClient.saveVoiceProfiles(nextAll);
      if (clientRef.current !== reqClient) return false;
      await reload(preferId, options?.preserveDirty ?? false);
      if (msg && clientRef.current === reqClient) setNotice(msg);
      return true;
    } catch (e) {
      if (clientRef.current === reqClient) {
        setError(e instanceof Error ? e.message : String(e));
      }
      return false;
    } finally {
      if (clientRef.current === reqClient) setBusy(false);
    }
  }

  function handleCancelDraft() {
    setError(null);
    setNotice(null);
    const prev =
      (prevSavedIdRef.current && scopedVoices.find((v) => v.id === prevSavedIdRef.current)) ||
      scopedVoices[0] ||
      null;
    setDraft(prev ? { ...prev } : null);
  }

  function handleSave() {
    if (!draft || busy) return;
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

  async function handleToggleEnabled(enabled: boolean) {
    if (!client || !draft || busy) return;
    const reqClient = client;
    const targetId = draft.id;
    const prevEnabled = draft.enabled;
    setDraft((cur) => (cur?.id === targetId ? { ...cur, enabled } : cur));
    if (!isSaved) return;
    const nextAll = allVoices.map((v) => {
      if (v.kind !== targetVoiceKind) return v;
      if (v.id === targetId) return { ...v, enabled };
      return enabled ? { ...v, enabled: false } : v;
    });
    const ok = await persistVoices(nextAll, targetId, undefined, { preserveDirty: true });
    if (!ok && clientRef.current === reqClient) {
      setDraft((cur) => (cur?.id === targetId ? { ...cur, enabled: prevEnabled } : cur));
    }
  }

  function handleSelectGeminiVoice(targetDraftId: string, voiceId: string, displayName: string) {
    setDraft((cur) =>
      cur?.id === targetDraftId ? { ...cur, voice: voiceId, voiceDisplayName: displayName } : cur,
    );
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
            onClick={() => setDraft({ ...v })}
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
                      disabled={busy}
                      onChange={(next) => void handleToggleEnabled(next)}
                      label="启用此语音渠道"
                    />
                    {isSaved && (
                      <Button onClick={() => setDeleteTarget(draft)} variant="danger">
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
                    <VoiceGeminiPanel
                      client={client}
                      draft={draft}
                      onSelectVoice={handleSelectGeminiVoice}
                      onNotice={setNotice}
                      onError={setError}
                    />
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
        busy={busy}
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteTarget) return;
          const reqClient = client;
          const nextAll = allVoices.filter((v) => v.id !== deleteTarget.id);
          setBusy(true);
          try {
            await reqClient.saveVoiceProfiles(nextAll);
          } catch (e) {
            if (clientRef.current === reqClient) {
              setBusy(false);
              throw e;
            }
            return;
          }
          if (clientRef.current !== reqClient) return;
          setDeleteTarget(null);
          setError(null);
          setNotice("语音渠道已删除");
          try {
            await reload(null);
          } catch (e) {
            if (clientRef.current === reqClient) {
              setError(e instanceof Error ? e.message : String(e));
            }
          } finally {
            if (clientRef.current === reqClient) setBusy(false);
          }
        }}
      />
    </div>
  );
}
