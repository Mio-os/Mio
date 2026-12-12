import { useEffect, useRef, useState } from "react";
import type { VideoProfile, VideoProtocol } from "@/api/configTypes";
import type { ComfyWorkflow } from "@/api/creationTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { EntityIcon } from "@/designsystem/components/EntityIcon";
import { IconButton } from "@/designsystem/components/IconButton";
import { ListRow } from "@/designsystem/components/ListRow";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS, StatusBanner } from "@/designsystem";
import { DisconnectedCard } from "@/shared/node/DisconnectedCard";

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
  const [comfyGraphJson, setComfyGraphJson] = useState("{}");
  const [comfyBusy, setComfyBusy] = useState(false);
  const [comfyMsg, setComfyMsg] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<VideoProfile | null>(null);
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
    const mergedProfile = access?.profile ? { ...item, ...access.profile } : { ...item };
    setComfyMsg(null);
    setComfyGraphJson(
      mergedProfile.workflow ? JSON.stringify(mergedProfile.workflow, null, 2) : "{}",
    );
    setDraft({ profile: mergedProfile, apiKey: access?.apiKey ?? "" });
  }

  async function handleVerifyComfy() {
    if (!client || !draft) return;
    let graph: Record<string, unknown>;
    try {
      const parsed = JSON.parse(comfyGraphJson || "{}");
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
        throw new Error("工作流必须是 JSON 对象");
      }
      graph = parsed as Record<string, unknown>;
    } catch (e) {
      setError(`ComfyUI 工作流 JSON 解析失败：${e instanceof Error ? e.message : String(e)}`);
      return;
    }
    setComfyBusy(true);
    setComfyMsg(null);
    setError(null);
    try {
      const res = await client.verifyComfyProfile(draft.profile.baseUrl, draft.apiKey, graph);
      const summary =
        typeof res === "string"
          ? res
          : res && typeof res === "object"
            ? JSON.stringify(res).slice(0, 160)
            : "通过";
      setComfyMsg(`工作流校验完成：${summary}`);
    } catch (e) {
      setError(`ComfyUI 工作流校验失败：${e instanceof Error ? e.message : String(e)}`);
    } finally {
      setComfyBusy(false);
    }
  }

  async function handleSave() {
    if (!client || !draft || !draft.profile.name.trim()) return;
    let nextWorkflow: ComfyWorkflow | null | undefined = draft.profile.workflow;
    if (draft.profile.protocol === "COMFYUI") {
      const trimmed = comfyGraphJson.trim();
      if (trimmed && trimmed !== "{}") {
        try {
          const parsed = JSON.parse(trimmed);
          if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
            throw new Error("工作流必须是 JSON 对象");
          }
          nextWorkflow = parsed as ComfyWorkflow;
        } catch (e) {
          setError(`ComfyUI 工作流 JSON 解析失败：${e instanceof Error ? e.message : String(e)}`);
          return;
        }
      }
    } else {
      nextWorkflow = null;
    }
    setBusy(true);
    setError(null);
    try {
      await client.saveVideoProfile(
        { ...draft.profile, name: draft.profile.name.trim(), workflow: nextWorkflow },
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
      <CardGroup title={`视频生成渠道（${list.length}）`} padding="list" divided>
        {list.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          list.map((item) => (
            <ListRow
              key={item.id}
              appearance="grouped"
              stopTrailingPropagation
              onClick={() => void openEdit(item)}
              leading={<EntityIcon name={item.name} brandType="provider" size={34} />}
              title={item.name}
              badge={
                <span className="rounded-full bg-[var(--mio-accent-soft)]/70 px-2 py-0.5 text-[10.5px] font-medium text-[var(--mio-accent-soft-fg)]">
                  {item.protocol}
                </span>
              }
              subtitle={
                <span className="font-mono">
                  {item.wireId || "默认模型"} · {item.aspectRatio}
                  {item.resolution ? ` · ${item.resolution}` : ""}
                </span>
              }
              trailing={
                <IconButton
                  label="删除视频渠道"
                  size="sm"
                  danger
                  onClick={() => setDeleteTarget(item)}
                >
                  <AppIcons.Delete className="h-3.5 w-3.5" />
                </IconButton>
              }
            />
          ))
        )}
      </CardGroup>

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
                    disabled={list.some((x) => x.id === draft.profile.id)}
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
                    className={`${FIELD_CLS} disabled:opacity-60`}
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

              {protoMeta.durations.length > 0 && (
                <FieldLabel label="默认时长（秒）">
                  <select
                    value={draft.profile.duration ?? ""}
                    onChange={(e) =>
                      setDraft({
                        ...draft,
                        profile: {
                          ...draft.profile,
                          duration: e.target.value ? Number(e.target.value) : null,
                        },
                      })
                    }
                    className={FIELD_CLS}
                  >
                    <option value="">默认</option>
                    {protoMeta.durations.map((sec) => (
                      <option key={sec} value={sec}>
                        {sec} 秒
                      </option>
                    ))}
                  </select>
                </FieldLabel>
              )}

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1.5fr_1fr]">
                <FieldLabel label="Base URL">
                  <input
                    value={draft.profile.baseUrl}
                    onChange={(e) =>
                      setDraft({ ...draft, profile: { ...draft.profile, baseUrl: e.target.value } })
                    }
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
                <FieldLabel label="请求路径（可选）">
                  <input
                    value={draft.profile.path}
                    onChange={(e) =>
                      setDraft({ ...draft, profile: { ...draft.profile, path: e.target.value } })
                    }
                    className={`${FIELD_CLS} font-mono`}
                  />
                </FieldLabel>
              </div>

              <FieldLabel label="API Key">
                <input
                  type="password"
                  value={draft.apiKey}
                  onChange={(e) => setDraft({ ...draft, apiKey: e.target.value })}
                  className={`${FIELD_CLS} font-mono`}
                />
              </FieldLabel>

              {draft.profile.protocol === "COMFYUI" && (
                <div className="flex flex-col gap-2 rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="text-[12px] font-medium text-[var(--mio-text)]">
                      ComfyUI 视频工作流 JSON
                    </span>
                    <button
                      type="button"
                      disabled={comfyBusy || !draft.profile.baseUrl.trim()}
                      onClick={() => void handleVerifyComfy()}
                      className={GHOST_BTN_CLS}
                    >
                      {comfyBusy ? "校验中…" : "校验工作流"}
                    </button>
                  </div>
                  <textarea
                    rows={4}
                    value={comfyGraphJson}
                    onChange={(e) => setComfyGraphJson(e.target.value)}
                    placeholder='{"output":"9","parameters":[...]}'
                    className={`${FIELD_CLS} resize-y font-mono text-[11.5px]`}
                  />
                  {comfyMsg && (
                    <div className="text-[11.5px] text-[var(--mio-accent)]">{comfyMsg}</div>
                  )}
                </div>
              )}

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

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除视频生成渠道？"
        description={
          deleteTarget ? `确定删除视频渠道「${deleteTarget.name}」？此操作不可撤销。` : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteTarget) return;
          const target = deleteTarget;
          setDeleteTarget(null);
          await client.deleteVideoProfile(target.id);
          await reload();
          setNotice(`已删除视频渠道：${target.name}`);
        }}
      />
    </div>
  );
}
