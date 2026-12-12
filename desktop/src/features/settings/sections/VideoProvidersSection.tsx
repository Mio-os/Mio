import { useEffect, useRef, useState } from "react";
import type { VideoProfile, VideoProtocol } from "@/api/configTypes";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { EntityIcon } from "@/designsystem/components/EntityIcon";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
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

const VIDEO_PROTOCOLS: {
  value: VideoProtocol;
  label: string;
  ratios: string[];
  durations: number[];
  resolutions: string[];
}[] = [
  { value: "SEEDANCE", label: "火山 Seedance", ratios: ["16:9", "9:16", "1:1"], durations: [5, 10], resolutions: ["480p", "720p"] },
  { value: "HAPPYHORSE", label: "阿里云通义视频", ratios: ["16:9", "9:16", "1:1", "4:3", "3:4"], durations: [5, 8, 10, 15], resolutions: ["480P", "720P", "1080P"] },
  { value: "COMFYUI", label: "ComfyUI", ratios: ["16:9"], durations: [], resolutions: [] },
];

interface VideoProvidersSectionProps {
  createSignal: number;
}

/** 提供商分栏 5：视频生成渠道（直连 `/creation/video-profiles`，配置独立隔离）。 */
export function VideoProvidersSection({ createSignal }: VideoProvidersSectionProps) {
  const client = useNodeStore((s) => s.client);
  const [list, setList] = useState<VideoProfile[]>([]);
  const [draft, setDraft] = useState<{ profile: VideoProfile; apiKey: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload() {
    if (!client) return;
    setList(await client.listVideoProfiles());
  }

  useEffect(() => {
    setError(null);
    setNotice(null);
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setError(null);
      setNotice(null);
      setDraft({
        profile: {
          id: `vid-${Date.now()}`,
          name: "",
          baseUrl: "https://ark.cn-beijing.volces.com/api/v3",
          wireId: "",
          aspectRatio: "16:9",
          protocol: "SEEDANCE",
          duration: 5,
          resolution: "720p",
          path: "",
        },
        apiKey: "",
      });
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return <DisconnectedCard />;

  const protoMeta =
    VIDEO_PROTOCOLS.find((p) => p.value === draft?.profile.protocol) ?? VIDEO_PROTOCOLS[0];

  async function openEdit(item: VideoProfile) {
    if (!client) return;
    const access = await client.getVideoProfileAccess(item.id).catch(() => null);
    setDraft({ profile: { ...item }, apiKey: access?.apiKey ?? "" });
  }

  async function handleSave() {
    if (!client || !draft || !draft.profile.name.trim()) return;
    setBusy(true);
    setError(null);
    try {
      await client.saveVideoProfile(
        { ...draft.profile, name: draft.profile.name.trim() },
        draft.apiKey.trim(),
      );
      setDraft(null);
      await reload();
      setNotice("视频渠道已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />
      <EntityCard className="flex flex-col gap-2.5">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
          视频生成渠道（{list.length}）
        </div>
        {list.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          <div className="flex flex-col gap-2">
            {list.map((item) => (
              <div
                key={item.id}
                onClick={() => void openEdit(item)}
                className="mio-tactile flex cursor-pointer items-center justify-between gap-3 rounded-[13px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-3"
              >
                <div className="flex min-w-0 items-center gap-3">
                  <EntityIcon name={item.name} brandType="provider" size={34} />
                  <div className="min-w-0">
                    <div className="flex items-center gap-2">
                      <span className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                        {item.name}
                      </span>
                      <span className="rounded-full bg-[var(--mio-accent-soft)]/70 px-2 py-0.5 text-[10.5px] font-medium text-[var(--mio-accent-soft-fg)]">
                        {item.protocol}
                      </span>
                    </div>
                    <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                      {item.wireId || "默认模型"} · {item.aspectRatio}
                      {item.resolution ? ` · ${item.resolution}` : ""}
                    </div>
                  </div>
                </div>
                <IconButton
                  label="删除视频渠道"
                  size="sm"
                  danger
                  onClick={(e) => {
                    e.stopPropagation();
                    void client.deleteVideoProfile(item.id).then(() => reload());
                  }}
                >
                  <AppIcons.Delete className="h-3.5 w-3.5" />
                </IconButton>
              </div>
            ))}
          </div>
        )}
      </EntityCard>

      <ModalDialog open={draft !== null} onClose={() => setDraft(null)} maxWidthClass="max-w-[520px]">
        {draft && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="text-[15px] font-semibold text-[var(--mio-text)]">视频生成渠道</span>
              <IconButton label="关闭" size="sm" onClick={() => setDraft(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex flex-col gap-3.5 p-5">
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <FieldLabel label="名称">
                  <input
                    autoFocus
                    value={draft.profile.name}
                    onChange={(e) =>
                      setDraft({ ...draft, profile: { ...draft.profile, name: e.target.value } })
                    }
                    className={FIELD_CLS}
                  />
                </FieldLabel>
                <FieldLabel label="视频协议">
                  <select
                    value={draft.profile.protocol}
                    onChange={(e) => {
                      const nextProto = e.target.value as VideoProtocol;
                      const meta = VIDEO_PROTOCOLS.find((x) => x.value === nextProto) ?? VIDEO_PROTOCOLS[0];
                      setDraft({
                        ...draft,
                        profile: {
                          ...draft.profile,
                          protocol: nextProto,
                          aspectRatio: meta.ratios[0],
                          duration: meta.durations[0] ?? null,
                          resolution: meta.resolutions[0] ?? null,
                        },
                      });
                    }}
                    className={FIELD_CLS}
                  >
                    {VIDEO_PROTOCOLS.map((p) => (
                      <option key={p.value} value={p.value}>
                        {p.label}
                      </option>
                    ))}
                  </select>
                </FieldLabel>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                <FieldLabel label="模型标识">
                  <input
                    value={draft.profile.wireId}
                    onChange={(e) =>
                      setDraft({ ...draft, profile: { ...draft.profile, wireId: e.target.value } })
                    }
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
                <FieldLabel label="宽高比">
                  <select
                    value={draft.profile.aspectRatio}
                    onChange={(e) =>
                      setDraft({
                        ...draft,
                        profile: { ...draft.profile, aspectRatio: e.target.value },
                      })
                    }
                    className={FIELD_CLS}
                  >
                    {protoMeta.ratios.map((r) => (
                      <option key={r} value={r}>
                        {r}
                      </option>
                    ))}
                  </select>
                </FieldLabel>
                <FieldLabel label="分辨率">
                  <select
                    value={draft.profile.resolution ?? ""}
                    onChange={(e) =>
                      setDraft({
                        ...draft,
                        profile: { ...draft.profile, resolution: e.target.value || null },
                      })
                    }
                    className={FIELD_CLS}
                  >
                    <option value="">默认</option>
                    {protoMeta.resolutions.map((r) => (
                      <option key={r} value={r}>
                        {r}
                      </option>
                    ))}
                  </select>
                </FieldLabel>
              </div>

              <FieldLabel label="Base URL">
                <input
                  value={draft.profile.baseUrl}
                  onChange={(e) =>
                    setDraft({ ...draft, profile: { ...draft.profile, baseUrl: e.target.value } })
                  }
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

              <div className="flex justify-end gap-2 pt-1">
                <button type="button" onClick={() => setDraft(null)} className={GHOST_BTN_CLS}>
                  取消
                </button>
                <button
                  type="button"
                  disabled={busy || !draft.profile.name.trim()}
                  onClick={() => void handleSave()}
                  className={PRIMARY_BTN_CLS}
                >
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
