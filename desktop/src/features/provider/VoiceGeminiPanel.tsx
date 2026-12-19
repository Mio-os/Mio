import { useEffect, useRef, useState } from "react";
import type { VoiceProfile } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { GeminiVoice } from "@/api/runtimeTypes";
import { Button, FieldLabel, TextInput } from "@/designsystem";

interface VoiceGeminiPanelProps {
  client: MioBackendClient;
  draft: VoiceProfile;
  onSelectVoice: (targetDraftId: string, voiceId: string, displayName: string) => void;
  onNotice: (msg: string | null) => void;
  onError: (msg: string | null) => void;
}

/** Gemini TTS 云端音色拉取与复刻子面板（与当前 draftId/client 严格绑定防串写）。 */
export function VoiceGeminiPanel({
  client,
  draft,
  onSelectVoice,
  onNotice,
  onError,
}: VoiceGeminiPanelProps) {
  const [geminiVoices, setGeminiVoices] = useState<GeminiVoice[]>([]);
  const [loadingGemini, setLoadingGemini] = useState(false);
  const [repOpen, setRepOpen] = useState(false);
  const [repName, setRepName] = useState("");
  const [repSampleB64, setRepSampleB64] = useState("");
  const [repSampleName, setRepSampleName] = useState("");
  const [repConsentB64, setRepConsentB64] = useState("");
  const [repConsentName, setRepConsentName] = useState("");
  const [replicating, setReplicating] = useState(false);

  const clientRef = useRef(client);
  clientRef.current = client;
  const draftIdRef = useRef(draft.id);
  draftIdRef.current = draft.id;
  const fetchSeqRef = useRef(0);
  const repSeqRef = useRef(0);
  const readSeqRef = useRef({ sample: 0, consent: 0 });

  useEffect(() => {
    fetchSeqRef.current += 1;
    repSeqRef.current += 1;
    readSeqRef.current.sample += 1;
    readSeqRef.current.consent += 1;
    setGeminiVoices([]);
    setLoadingGemini(false);
    setReplicating(false);
    setRepOpen(false);
    setRepName("");
    setRepSampleB64("");
    setRepSampleName("");
    setRepConsentB64("");
    setRepConsentName("");
  }, [client, draft.id]);

  function pickAudioBase64(
    slot: "sample" | "consent",
    file: File | undefined,
    setB64: (v: string) => void,
    setFileName: (v: string) => void,
  ) {
    if (!file) return;
    if (file.size > 20 * 1024 * 1024) {
      setB64("");
      setFileName("");
      onError(`音频文件「${file.name}」超过 20 MB 上限`);
      return;
    }
    const reqClient = client;
    const targetDraftId = draft.id;
    const readSeq = ++readSeqRef.current[slot];
    setFileName(file.name);
    setB64("");
    const reader = new FileReader();
    reader.onload = () => {
      if (
        readSeq !== readSeqRef.current[slot] ||
        clientRef.current !== reqClient ||
        draftIdRef.current !== targetDraftId
      ) {
        return;
      }
      const s = typeof reader.result === "string" ? reader.result : "";
      setB64(s.includes(",") ? s.slice(s.indexOf(",") + 1) : s);
    };
    reader.onerror = () => {
      if (
        readSeq !== readSeqRef.current[slot] ||
        clientRef.current !== reqClient ||
        draftIdRef.current !== targetDraftId
      ) {
        return;
      }
      setB64("");
      setFileName("");
      onError(`读取音频文件「${file.name}」失败`);
    };
    reader.readAsDataURL(file);
  }

  async function handleFetchGeminiVoices() {
    if (loadingGemini) return;
    const reqClient = client;
    const targetDraftId = draft.id;
    const seq = ++fetchSeqRef.current;
    setLoadingGemini(true);
    onError(null);
    try {
      const list = await reqClient.listGeminiVoices(draft);
      if (
        seq !== fetchSeqRef.current ||
        clientRef.current !== reqClient ||
        draftIdRef.current !== targetDraftId
      ) {
        return;
      }
      setGeminiVoices(list);
      onNotice(`已获取 ${list.length} 个 Gemini 音色`);
    } catch (e) {
      if (
        seq !== fetchSeqRef.current ||
        clientRef.current !== reqClient ||
        draftIdRef.current !== targetDraftId
      ) {
        return;
      }
      onError(`拉取 Gemini 音色失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      if (
        seq === fetchSeqRef.current &&
        clientRef.current === reqClient &&
        draftIdRef.current === targetDraftId
      ) {
        setLoadingGemini(false);
      }
    }
  }

  async function handleReplicateGeminiVoice() {
    if (replicating || !repName.trim() || !repSampleB64 || !repConsentB64) return;
    const reqClient = client;
    const targetDraftId = draft.id;
    const seq = ++repSeqRef.current;
    setReplicating(true);
    onError(null);
    try {
      const created = await reqClient.replicateGeminiVoice(
        draft,
        repName.trim(),
        repSampleB64,
        repConsentB64,
      );
      if (
        seq !== repSeqRef.current ||
        clientRef.current !== reqClient ||
        draftIdRef.current !== targetDraftId
      ) {
        return;
      }
      if (!created?.id) {
        throw new Error("音色复刻结果未确认，请先点击「获取云端音色」核对");
      }
      setGeminiVoices((prev) => [created, ...prev.filter((v) => v.id !== created.id)]);
      onSelectVoice(targetDraftId, created.id, created.displayName);
      setRepOpen(false);
      setRepName("");
      setRepSampleB64("");
      setRepSampleName("");
      setRepConsentB64("");
      setRepConsentName("");
      onNotice(`音色复刻成功：${created.displayName || created.id}`);
    } catch (e) {
      if (
        seq !== repSeqRef.current ||
        clientRef.current !== reqClient ||
        draftIdRef.current !== targetDraftId
      ) {
        return;
      }
      onError(`音色复刻失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      if (
        seq === repSeqRef.current &&
        clientRef.current === reqClient &&
        draftIdRef.current === targetDraftId
      ) {
        setReplicating(false);
      }
    }
  }

  return (
    <div className="flex flex-col gap-2.5 rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="text-[12px] font-medium text-[var(--mio-text)]">Gemini 音色与复刻</span>
        <div className="flex items-center gap-1.5">
          <Button
            disabled={loadingGemini}
            onClick={() => void handleFetchGeminiVoices()}
            variant="secondary"
          >
            {loadingGemini ? "拉取中…" : "拉取音色"}
          </Button>
          <Button onClick={() => setRepOpen((v) => !v)} variant="secondary">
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
                onClick={() => onSelectVoice(draft.id, gv.id, gv.displayName)}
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
                  pickAudioBase64("sample", e.target.files?.[0], setRepSampleB64, setRepSampleName)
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
                    "consent",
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
              disabled={replicating || !repName.trim() || !repSampleB64 || !repConsentB64}
              onClick={() => void handleReplicateGeminiVoice()}
              variant="primary"
            >
              {replicating ? "复刻中…" : "提交复刻"}
            </Button>
          </div>
        </div>
      )}
    </div>
  );
}
