import { useEffect, useRef, useState } from "react";
import type { TtsPlaybackMode, VoiceProfile, VoiceProtocol } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { EntityIcon } from "@/designsystem/components/EntityIcon";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import {
  DisconnectedCard,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "./SocketGuard";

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

/** 提供商分栏 3 & 4：语音识别 (ASR) / 语音合成 (TTS)，各自独立展示并按 `VoiceKind` 隔离保存。 */
export function VoiceProvidersSection({ kind, createSignal }: VoiceProvidersSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [allVoices, setAllVoices] = useState<VoiceProfile[]>([]);
  const [draft, setDraft] = useState<VoiceProfile | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  const targetVoiceKind = kind === "asr" ? "ASR" : "TTS";
  const protocolOptions = kind === "asr" ? ASR_PROTOCOLS : TTS_PROTOCOLS;

  async function reload() {
    if (!client) return;
    setAllVoices(await client.listVoiceProfiles());
  }

  useEffect(() => {
    setError(null);
    setNotice(null);
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client, kind]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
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

  async function persistVoices(nextAll: VoiceProfile[], msg?: string) {
    if (!client) return;
    setBusy(true);
    setError(null);
    try {
      await client.saveVoiceProfiles(nextAll);
      await reload();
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
    setDraft(null);
    void persistVoices(nextAll, `${targetVoiceKind === "ASR" ? "语音识别" : "语音合成"}渠道已保存`);
  }

  function handleToggleEnabled(target: VoiceProfile, enabled: boolean) {
    const nextAll = allVoices.map((v) => {
      if (v.kind !== targetVoiceKind) return v;
      if (v.id === target.id) return { ...v, enabled };
      return enabled ? { ...v, enabled: false } : v;
    });
    void persistVoices(nextAll);
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <EntityCard className="flex flex-col gap-2.5">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
          {targetVoiceKind === "ASR" ? "语音识别（ASR）渠道" : "语音合成（TTS）渠道"}（{scopedVoices.length}）
        </div>
        {scopedVoices.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          <div className="flex flex-col gap-2">
            {scopedVoices.map((v) => (
              <div
                key={v.id}
                onClick={() => setDraft({ ...v })}
                className="mio-tactile flex cursor-pointer items-center justify-between gap-3 rounded-[13px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-3"
              >
                <div className="flex min-w-0 items-center gap-3">
                  <EntityIcon
                    name={v.name || v.protocol}
                    brandType="provider"
                    size={34}
                  />
                  <div className="min-w-0">
                    <div className="flex items-center gap-2">
                      <span className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                        {v.name || v.model || "未命名"}
                      </span>
                      <span className="rounded-full bg-[var(--mio-accent-soft)]/70 px-2 py-0.5 text-[10.5px] font-medium text-[var(--mio-accent-soft-fg)]">
                        {v.protocol}
                      </span>
                    </div>
                    <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                      {v.model || "默认模型"}
                      {targetVoiceKind === "TTS" && v.voice ? ` · 音色 ${v.voice}` : ""}
                    </div>
                  </div>
                </div>
                <div className="flex shrink-0 items-center gap-2" onClick={(e) => e.stopPropagation()}>
                  <TactileSwitch
                    checked={v.enabled}
                    onChange={(enabled) => handleToggleEnabled(v, enabled)}
                    label={v.name || v.id}
                  />
                  <IconButton
                    label="删除语音渠道"
                    size="sm"
                    danger
                    onClick={() =>
                      void persistVoices(allVoices.filter((x) => x.id !== v.id), "已删除渠道")
                    }
                  >
                    <AppIcons.Delete className="h-3.5 w-3.5" />
                  </IconButton>
                </div>
              </div>
            ))}
          </div>
        )}
      </EntityCard>

      <ModalDialog open={draft !== null} onClose={() => setDraft(null)} maxWidthClass="max-w-[540px]">
        {draft && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="text-[15px] font-semibold text-[var(--mio-text)]">
                {targetVoiceKind === "ASR" ? "语音识别渠道" : "语音合成渠道"}
              </span>
              <IconButton label="关闭" size="sm" onClick={() => setDraft(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex max-h-[75vh] flex-col gap-3.5 overflow-y-auto p-5">
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <FieldLabel label="名称">
                  <input
                    autoFocus
                    value={draft.name}
                    onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                    className={FIELD_CLS}
                  />
                </FieldLabel>
                <FieldLabel label="语音协议">
                  <select
                    value={draft.protocol}
                    onChange={(e) => setDraft({ ...draft, protocol: e.target.value as VoiceProtocol })}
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
                </>
              )}

              <div className="flex justify-end gap-2 pt-1">
                <button type="button" onClick={() => setDraft(null)} className={GHOST_BTN_CLS}>
                  取消
                </button>
                <button type="button" disabled={busy} onClick={handleSave} className={PRIMARY_BTN_CLS}>
                  保存
                </button>
              </div>
            </div>
          </>
        )}
      </ModalDialog>
    </div>
  );
}
